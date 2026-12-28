"""Starts a project's own run task with the bridge agent added, and stops the game safely."""
import hashlib
import json
import os
import re
import subprocess
import time
from pathlib import Path

from . import client
from .client import BridgeError
from .process import end_own_tree, end_process, free_memory, is_same_process, process_started_ms
from .profile import Profile
from .runfolder import prepare_run_folder
from .session import create_session, read_answer
from .slots import Slots

INIT_SCRIPT = Path(__file__).with_name('bridge.init.gradle')
READY = {'title', 'menu', 'in_world'}
MIN_FREE_GB = 6  # one game, its Gradle and some room for the author's programs


class GameHandle:
    def __init__(self, game_id: str, folder: Path, token: str, run_dir: Path, build: subprocess.Popen, log,
                 slots: Slots, lock: Path, stop_limit_s: float):
        self.game_id = game_id
        self.folder = folder
        self.log_path = run_dir / 'logs' / 'latest.log'
        self.pid = 0
        self._call = lambda port, operation, args: client.call(port, token, operation, args)  # keeps the token out of vars()
        self._port = 0
        self._started_ms = 0
        self._build = build
        self._log = log
        self._slots = slots
        self._lock = lock
        self._stop_limit_s = stop_limit_s
        self._closed = False

    @property
    def exit_code(self) -> int | None:
        """Of the Gradle run: 0 only if the game ended without an error. None while it runs."""
        return self._build.returncode

    def __repr__(self) -> str:
        return f'<GameHandle {self.game_id} pid {self.pid}>'

    def _attach(self, game: dict) -> None:
        if not is_same_process(game['pid'], game['started_ms']):
            raise BridgeError('NOT_OUR_GAME', f'Process {game["pid"]} is not the game that answered.')
        self.pid, self._port, self._started_ms = game['pid'], game.get('port', 0), game['started_ms']

    def _running(self) -> bool:
        return is_same_process(self.pid, self._started_ms)

    def call(self, operation: str, **args) -> dict:
        if not self._running():
            self._finish()
            raise BridgeError('NOT_RUNNING', f'{self.game_id} is no longer running.')
        return self._call(self._port, operation, args)

    def status(self) -> dict:
        try:
            return self.call('status')
        except BridgeError as e:
            if not self._running():
                self._finish()
                return {'state': 'not_running'}
            if e.code == 'GAME_NOT_RESPONDING':
                return {'state': 'not_responding'}
            raise

    def stop(self) -> bool:
        """Returns True if the game closed by itself, False if it had to be ended."""
        if self._closed or not self._running():
            self._finish()
            return True
        try:
            self.call('stop')
        except BridgeError:
            pass  # a frozen game can't answer; the time limit below decides
        by_itself = self._wait_for_exit(self._stop_limit_s)
        if not by_itself and not end_process(self.pid, self._started_ms) and self._running():
            raise BridgeError('STOP_FAILED', f'{self.game_id} (process {self.pid}) could not be ended.')
        self._finish()
        return by_itself

    def _wait_for_exit(self, limit_s: float) -> bool:
        end = time.monotonic() + limit_s
        while self._running():
            if time.monotonic() > end:
                return False
            time.sleep(0.1)
        return True

    def _finish(self) -> None:
        """After the game is gone: let Gradle end, then free everything."""
        if self._closed:
            return
        self._closed = True
        try:
            try:
                self._build.wait(timeout=30)
            except subprocess.TimeoutExpired:
                end_own_tree(self._build)
        finally:  # also after Ctrl+C
            self._release()

    def _release(self) -> None:
        self._closed = True
        try:
            self._log.close()
        finally:
            try:
                self._slots.release()
            finally:
                self._lock.unlink(missing_ok=True)


class Launcher:
    def __init__(self, agent_jar: Path, home: Path, slot_bases: tuple[Path, Path] | None = None, stop_limit_s: float = 20):
        self.agent_jar = Path(agent_jar).resolve()
        self.home = Path(home)
        self.games: list[GameHandle] = []
        self._slot_bases = slot_bases
        self._stop_limit_s = stop_limit_s

    def start(self, profile: Profile) -> GameHandle:
        """Starts the game and returns once it shows a screen."""
        if not self.agent_jar.is_file():
            raise BridgeError('NO_AGENT', f'{self.agent_jar.name} is missing. Build it with: gradlew :agent:shadowJar')
        command = self._command(profile)
        lock = self._lock_run_folder(profile.run_dir)
        try:
            free = free_memory()
            if free < MIN_FREE_GB << 30:
                raise BridgeError('NOT_ENOUGH_MEMORY', f'Only {free / (1 << 30):.1f} GB of memory is free; '
                                                       f'a game needs {MIN_FREE_GB} GB. Close something first.')
            slots = Slots.reserve(self._slot_bases)
        except BaseException:
            lock.unlink()
            raise
        log = None
        try:
            prepare_run_folder(profile.run_dir)
            game_id, folder, token = create_session(self.home, profile)
            log = (folder / 'gradle.log').open('wb')
            build = subprocess.Popen(command, cwd=profile.project, env=self._environment(profile, folder),
                                     stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                     creationflags=subprocess.CREATE_NO_WINDOW)
        except BaseException:
            if log:
                log.close()
            slots.release()
            lock.unlink()
            raise
        game = GameHandle(game_id, folder, token, profile.run_dir, build, log, slots, lock, self._stop_limit_s)
        try:
            self._write_lock(lock, folder=str(folder.resolve()), slots=[str(p.resolve()) for p in slots.paths],
                             build=[build.pid, process_started_ms(build.pid)])
            self._wait_until_ready(game, build, profile.start_timeout_s)
        except BridgeError as e:
            if e.code != 'NOT_OUR_GAME':
                if game.pid:
                    end_process(game.pid, game._started_ms)
                end_own_tree(build)
            game._release()
            raise
        except BaseException:  # Ctrl+C while the game is loading
            if game.pid:
                end_process(game.pid, game._started_ms)
            end_own_tree(build)
            game._release()
            raise
        self.games.append(game)
        return game

    @staticmethod
    def _command(profile: Profile) -> list[str] | str:
        program = profile.project / profile.gradle[0]
        first = str(program) if program.is_file() else profile.gradle[0]
        command = [first, *profile.gradle[1:], '-I', str(INIT_SCRIPT), profile.task]
        if not first.lower().endswith(('.bat', '.cmd')):
            return command
        # cmd.exe runs these. Without quotes, characters such as ( & ^ in a path would mean something to it
        line = ' '.join(f'"{part}"' for part in command)
        if '"' in ''.join(command) or re.search('%[^%]+%', line):
            raise BridgeError('BAD_PROFILE', f'{profile.name}: the project path and gradle can\'t contain " or two %.')
        return line

    def _environment(self, profile: Profile, folder: Path) -> dict[str, str]:
        return dict(os.environ) | {
            'JAVA_HOME': str(profile.gradle_java),
            'CAKE_MINECRAFT_MCP_TASK': profile.task,
            'CAKE_MINECRAFT_MCP_AGENT': str(self.agent_jar),
            'CAKE_MINECRAFT_MCP_SESSION': str(folder.resolve()),
        }

    def _lock_run_folder(self, run_dir: Path) -> Path:
        locks = self.home / 'locks'
        locks.mkdir(parents=True, exist_ok=True)
        lock = locks / hashlib.sha256(os.path.normcase(run_dir).encode()).hexdigest()[:16]
        for _ in range(2):
            try:
                lock.touch(exist_ok=False)
                self._write_lock(lock)
                return lock
            except FileExistsError:
                try:
                    old = json.loads(lock.read_text(encoding='utf-8'))
                    owner = old['pid'], old['started_ms']
                except (OSError, ValueError, KeyError, TypeError):
                    raise BridgeError('RUN_FOLDER_IN_USE', f'The lock of this run folder ({run_dir.name}) can\'t be read. '
                                                           f'If no game uses the folder, delete {lock}.') from None
                if is_same_process(*owner):
                    break
                self._refuse_leftover_game(old)
                Slots.release_of_dead([Path(p) for p in old.get('slots', [])], old['pid'])
                lock.unlink(missing_ok=True)
        raise BridgeError('RUN_FOLDER_IN_USE', f'Another game already uses this run folder ({run_dir.name}).')

    @staticmethod
    def _write_lock(lock: Path, **more) -> None:
        """Who holds the run folder, and what to look for if that server is gone."""
        me = os.getpid()
        temp = lock.with_suffix(f'.{me}.tmp')
        temp.write_text(json.dumps({'pid': me, 'started_ms': process_started_ms(me)} | more), encoding='utf-8')
        os.replace(temp, lock)

    @staticmethod
    def _refuse_leftover_game(old: dict) -> None:
        """The server that started it was killed. Its game may hold unsaved work, so it isn't ours to end."""
        if 'folder' not in old:
            return
        game = read_answer(Path(old['folder']), 'game.json')
        for pid, started_ms in ([(game['pid'], game['started_ms'])] if game else []) + [old['build']]:
            if started_ms and is_same_process(pid, started_ms):
                raise BridgeError('LEFTOVER_GAME', f'A game from an earlier session still uses this run folder '
                                                   f'(process {pid}). Close it first.')

    @staticmethod
    def _wait_until_ready(game: GameHandle, build: subprocess.Popen, limit_s: float) -> None:
        end = time.monotonic() + limit_s
        while time.monotonic() < end:
            if error := read_answer(game.folder, 'error.json'):
                game._attach(error)  # the game itself may run well, but nobody could control it
                raise BridgeError(error['code'], error['message'])
            if not game.pid and (info := read_answer(game.folder, 'game.json')):
                game._attach(info)
            if game.pid and game._running():
                try:
                    if game.call('status')['state'] in READY:
                        return
                except BridgeError as e:
                    if e.code not in ('GAME_NOT_RESPONDING', 'NOT_RUNNING'):  # busy while it loads
                        raise
            elif game.pid or build.poll() is not None:
                raise Launcher._ended_early(game.folder)
            time.sleep(0.25)
        raise BridgeError('START_TIMEOUT', f'The game showed no screen within {limit_s:g} s.')

    @staticmethod
    def _ended_early(folder: Path) -> BridgeError:
        text = (folder / 'gradle.log').read_text(encoding='utf-8', errors='replace')
        last = '\n'.join([line for line in text.splitlines() if line.strip()][-15:])
        code = 'BUILD_FAILED' if 'BUILD FAILED' in text else 'GAME_ENDED_EARLY'
        return BridgeError(code, f'The run ended before the game was ready. Last lines of gradle.log:\n{last}')

"""Starts a project's own run task with the bridge agent added, and stops the game safely."""
import hashlib
import os
import subprocess
import time
from pathlib import Path

from . import client
from .client import BridgeError
from .process import end_own_tree, end_process, free_memory, is_same_process, process_started_ms
from .profile import Profile
from .runfolder import prepare_run_folder
from .session import create_session, read_game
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

    def __repr__(self) -> str:
        return f'<GameHandle {self.game_id} pid {self.pid}>'

    def _attach(self, game: dict) -> None:
        if not is_same_process(game['pid'], game['started_ms']):
            raise BridgeError('NOT_OUR_GAME', f'Process {game["pid"]} is not the game that wrote game.json.')
        self.pid, self._port, self._started_ms = game['pid'], game['port'], game['started_ms']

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
            self._build.wait(timeout=30)
        except subprocess.TimeoutExpired:
            end_own_tree(self._build)
        self._release()

    def _release(self) -> None:
        self._closed = True
        self._log.close()
        self._slots.release()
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
        free = free_memory()
        if free < MIN_FREE_GB << 30:
            raise BridgeError('NOT_ENOUGH_MEMORY', f'Only {free / (1 << 30):.1f} GB of memory is free; '
                                                   f'a game needs {MIN_FREE_GB} GB. Close something first.')
        lock = self._lock_run_folder(profile.run_dir)
        try:
            slots = Slots.reserve(self._slot_bases)
        except BaseException:
            lock.unlink()
            raise
        log = None
        try:
            prepare_run_folder(profile.run_dir)
            game_id, folder, token = create_session(self.home, profile)
            log = (folder / 'gradle.log').open('wb')
            build = subprocess.Popen(self._command(profile), cwd=profile.project, env=self._environment(profile, folder),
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
    def _command(profile: Profile) -> list[str]:
        program = profile.project / profile.gradle[0]
        first = str(program) if program.is_file() else profile.gradle[0]
        return [first, *profile.gradle[1:], '-I', str(INIT_SCRIPT), profile.task]

    def _environment(self, profile: Profile, folder: Path) -> dict[str, str]:
        return dict(os.environ) | {
            'JAVA_HOME': str(profile.gradle_java),
            'MC_DEV_BRIDGE_TASK': profile.task,
            'MC_DEV_BRIDGE_AGENT': str(self.agent_jar),
            'MC_DEV_BRIDGE_SESSION': str(folder.resolve()),
        }

    def _lock_run_folder(self, run_dir: Path) -> Path:
        locks = self.home / 'locks'
        locks.mkdir(parents=True, exist_ok=True)
        lock = locks / hashlib.sha256(os.path.normcase(run_dir).encode()).hexdigest()[:16]
        me = os.getpid()
        for _ in range(2):
            try:
                with lock.open('x', encoding='ascii') as file:
                    file.write(f'{me} {process_started_ms(me)}')
                return lock
            except FileExistsError:
                try:
                    pid, started_ms = map(int, lock.read_text(encoding='ascii').split())
                except (OSError, ValueError):
                    break
                if is_same_process(pid, started_ms):
                    break
                lock.unlink(missing_ok=True)  # the server that wrote it is gone
        raise BridgeError('RUN_FOLDER_IN_USE', f'Another game already uses this run folder ({run_dir.name}).')

    @staticmethod
    def _wait_until_ready(game: GameHandle, build: subprocess.Popen, limit_s: float) -> None:
        end = time.monotonic() + limit_s
        while time.monotonic() < end:
            if not game.pid and (info := read_game(game.folder)):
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

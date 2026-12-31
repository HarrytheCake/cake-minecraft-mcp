"""Starts a project's own run task with the bridge agent added."""
import hashlib
import json
import os
import re
import subprocess
import threading
import time
from collections.abc import Callable, Sequence
from contextlib import contextmanager
from pathlib import Path

from .client import BridgeError
from .direct import DirectStart, about, copy_run_folder, in_copy, record_path
from .files import remove, write_whole
from .game import GameHandle, crash_error
from .modrinth import Found, Modrinth
from .modsfolder import LOADERS, clean, install, loader_needed, numbers, takes_release_jars
from .profile import Profile
from .runfolder import prepare_run_folder
from .session import create_session, read_answer
from .slots import SharedSlots, Slots
from .system import (command_line, end_process, free_memory, is_same_process, process_started_ms, send_new_windows_back,
                     start_in_own_console)
from .worldcopy import WORLD, copy_world

INIT_SCRIPT = Path(__file__).with_name('bridge.init.gradle')
READY = {'title', 'menu', 'in_world'}
MIN_FREE_GB = 6  # one game, its Gradle and some room for the author's programs
MIN_FREE_WITHOUT_GRADLE_GB = 4
LOADING_GB = 3  # what a game that is still loading will take soon
KEPT_FREE_GB = 2.5  # for the author's programs, when a game's own need is known
WINDOW_WATCH_S = 0.02  # how long a new window may cover the author's
REFUSED_CHECK_S = 1  # how often the log is searched for mods that don't fit
CRASH_WINDOW_S = 5  # some loaders show a crash in a window instead of ending the game
WORLD_WAIT_S = 20  # the title may show for a moment before the world loads; a question to the player stays


# Whatever the profile allows: with these an agent could start any program
RUNS_SOMETHING = re.compile(r'-XX:(OnError|OnOutOfMemoryError|Flags|VMOptionsFile)\b')


def has_quick_play(version: str) -> bool:
    """Whether the game itself can start with a world. Before 1.20 the agent opens it."""
    number = re.match(r'(\d+)\.(\d+)', version)
    if not number:
        raise BridgeError('NOT_ON_THIS_VERSION', f'Minecraft {version} is no release, so it can\'t start with a world. Start without open_world.')
    return tuple(map(int, number.groups())) >= (1, 20)


def check_jvm_args(profile: Profile, args: Sequence[str]) -> None:
    for arg in args:
        if '"' in arg or not arg.isascii() or not arg.isprintable():  # Java on Windows would split or change these
            raise BridgeError('JVM_ARG_REFUSED', f'{arg[:200]} can\'t be passed on unchanged: use only ASCII characters, without " '
                                                 f'or line breaks.')
        if RUNS_SOMETHING.match(arg):
            raise BridgeError('JVM_ARG_REFUSED', f'{arg[:200]} is never allowed: Java would run a command or read more arguments from a file.')
        if not arg.startswith(profile.allowed_jvm_args):
            allowed = ', '.join(profile.allowed_jvm_args) or 'none'
            raise BridgeError('JVM_ARG_REFUSED', f'The profile {profile.name} doesn\'t allow {arg[:200]}. Allowed beginnings: '
                                                 f'{allowed}. Only the author can change `allowed_jvm_args` in the profile.')


def check_mods(profile: Profile, mods: Sequence[str]) -> None:
    if mods and not profile.allow_mods:
        raise BridgeError('MODS_NOT_ALLOWED', f'The profile {profile.name} doesn\'t allow mods from Modrinth. Only the author can change that, '
                                              f'with `allow_mods = true` in the profile.')
    if mods and not takes_release_jars(profile.mc_version, profile.loader):
        raise BridgeError('MODS_NOT_ON_THIS_VERSION', f'A dev client of Minecraft {profile.mc_version} on {profile.loader} can\'t load mods as '
                                                      f'they are released: the names inside differ. Add them to the project\'s own build.')


def loader_too_old(needed: dict, has: str, what_to_do: str) -> BridgeError:
    return BridgeError('LOADER_TOO_OLD', f'{needed["needed_by"]} needs {needed["name"]} {needed["at_least"]} or newer, and this start has {has}. '
                                         f'{what_to_do}')


def read_text(path: Path) -> str:
    try:
        return path.read_text(encoding='utf-8')
    except OSError:
        return ''


@contextmanager
def quiet_windows(game: GameHandle):
    """The agent only keeps the focus away from new windows. In a thread: a loading game may take seconds to answer."""
    done, seen = threading.Event(), set()

    def watch() -> None:
        while not done.wait(WINDOW_WATCH_S):
            if game.pid:
                send_new_windows_back(*game.identity, seen)

    if game.profile.quiet_start:
        threading.Thread(target=watch, daemon=True).start()
    try:
        yield
    finally:
        done.set()


class Launcher:
    """Its methods may be called from several threads."""

    def __init__(self, agent_jar: Path, home: Path, slot_bases: tuple[Path, Path] | None = None, stop_limit_s: float = 20,
                 save_limit_s: float = 60, max_games: int = 2, modrinth: Modrinth | None = None):
        self.agent_jar = Path(agent_jar).resolve()
        self.home = Path(home)
        self.games: list[GameHandle] = []
        self.max_games = max_games
        self.modrinth = modrinth or Modrinth(self.home / 'mods')
        self._slot_bases = slot_bases
        self._shared_slots = SharedSlots(slot_bases, max_games) if max_games > 2 else None
        self._stop_limit_s = stop_limit_s
        self._save_limit_s = save_limit_s  # while a world is open
        self._preparing = threading.Lock()  # one start at a time looks at locks, memory and slots
        self._loading = 0.0  # GB that games which are still loading will take
        self._foreign: list[tuple[GameHandle, list]] = []

    def start(self, profile: Profile, cancel: threading.Event | None = None,
              created: Callable[[GameHandle], None] = lambda game: None, *, open_world: bool = False,
              jvm_args: Sequence[str] = (), without_gradle: bool = False, copy: int = 0, mods: Sequence[str] = ()) -> GameHandle:
        """Starts the game and returns once it shows a screen, or when the time is up if it can't tell whether it does.

        `created` gets it as soon as it has an ID. With `open_world` it returns once a copy of the template world is open.
        `without_gradle` uses the last normal start's Java command, so nothing is compiled. `copy` does that in a run folder of its own.
        `mods` are added for this start, with the libraries they need.
        """
        check_jvm_args(profile, jvm_args)
        quick_play = open_world and has_quick_play(profile.mc_version)
        if not self.agent_jar.is_file():
            raise BridgeError('NO_AGENT', f'{self.agent_jar.name} is missing. Build it with: gradlew :agent:shadowJar')
        if not profile.project.is_dir():
            raise BridgeError('BAD_PROFILE', f'{profile.name}: the project folder does not exist.')
        check_mods(profile, mods)
        original = profile
        direct = DirectStart(self.home, profile) if without_gradle or copy else None
        profile = in_copy(self.home, profile, copy)
        command = direct or self._command(profile)
        cancel = cancel or threading.Event()
        extra = {'jvm_args': list(jvm_args), 'args': ['--quickPlaySingleplayer', WORLD] if quick_play else []}
        found = self.modrinth.find(mods, profile.mc_version, profile.loader, cancel) if mods else None
        jars = self.modrinth.fetch(found.files, cancel) if found else []
        self.tidy()
        with self._preparing:
            size = direct.size_gb(jvm_args) if direct else None
            needed = MIN_FREE_GB if not direct else min(MIN_FREE_WITHOUT_GRADLE_GB, KEPT_FREE_GB + size) if size else MIN_FREE_WITHOUT_GRADLE_GB
            takes = min(LOADING_GB, size or LOADING_GB)
            lock, slots = self._reserve(profile, needed)
            self._loading += takes
        try:
            try:
                copy_run_folder(original, profile.run_dir, cancel)
                clean(profile.run_dir)  # a server that was killed left them
                added = self._add_mods(profile, found, jars, cancel, direct)
            except BaseException as e:
                self._clean(profile.run_dir)
                slots.release()
                remove(lock)
                if isinstance(e, OSError):  # shutil.Error too
                    raise BridgeError('RUN_FOLDER_NOT_READY', f'{profile.run_dir} could not be prepared: {str(e)[:500]}') from None
                raise
            game = self._run(profile, command, extra, lock, slots, cancel if open_world else None, added.get('loader'))
            game.added = added
            try:
                game.cancel = cancel
                created(game)
                with quiet_windows(game):
                    self._wait_until_ready(game, open_world, quick_play)
                if was := read_text(game.folder / 'loader_was'):
                    added['loader']['instead_of'] = was
                game.phase = 'running'
            except BaseException as e:  # also Ctrl+C while the game is loading
                if isinstance(e, BridgeError) and e.code == 'NOT_OUR_GAME':
                    self._leave_alone(game)
                elif why := self._cannot_close(game):
                    game.phase = 'running'
                    self.games.append(game)
                    if isinstance(e, BridgeError):
                        raise BridgeError(e.code, f'{e.message} {why}') from None
                else:
                    self._give_up(game)
                raise
        finally:
            with self._preparing:
                self._loading -= takes
        self.games.append(game)
        return game

    def _add_mods(self, profile: Profile, found: Found | None, jars: list[Path], cancel: threading.Event, direct: DirectStart | None) -> dict:
        """Puts them into the run folder and finds out which loader version all mods there need."""
        if not profile.allow_mods:
            return {}
        added = {}
        if found:
            already = install(profile.run_dir, found.files, jars, profile.loader)
            names = {entry['mod'] for entry in already}
            added['mods'] = [{'mod': file.mod, 'version': file.version} | ({'needed_by': file.needed_by} if file.needed_by else {})
                             for file in found.files if file.mod not in names]
            added |= {'already_there': already} if already else {}
            added |= {'missing': found.missing} if found.missing else {}
        if needed := loader_needed(profile.run_dir, profile.loader, lambda url: self.modrinth.read(url, cancel)):
            added['loader'] = needed
            has = direct and direct.loader_version(LOADERS[profile.loader][1])
            if has and numbers(has) < numbers(needed['at_least']):
                raise loader_too_old(needed, has, 'Start normally once with the same mods, then this works too.')
        return added

    @staticmethod
    def _clean(run_dir: Path) -> None:
        try:
            clean(run_dir)
        except OSError:
            pass  # the next start in this run folder tries again

    def tidy(self) -> None:
        """Frees what belongs to games that have ended, for example because the author closed the window."""
        for game in list(self.games):
            if game.phase == 'running' and not game.running():
                game.finish()
        for game, process in list(self._foreign):
            if game.phase == 'foreign' and not is_same_process(*process) and game._build.poll() is not None:
                game.release()

    def left_over(self) -> list[dict]:
        """Games of servers that were killed. They may hold unsaved work, so ending them is up to the author."""
        found = []
        for lock in self._locks():
            try:
                old = json.loads(lock.read_text(encoding='utf-8'))
                if not is_same_process(old['pid'], old['started_ms']) and (pid := self._process_of(old)):
                    found.append({'game': Path(old['folder']).name, 'process': pid})
            except (OSError, ValueError, KeyError, TypeError):
                pass  # being written, or already gone
        return found

    def _reserve(self, profile: Profile, needed: float) -> tuple[Path, Slots]:
        self._free_after_dead_servers()
        lock = self._lock_run_folder(profile.run_dir)
        try:
            free, needed = free_memory(), needed + self._loading
            if free < needed * (1 << 30):
                also = ' while others are loading' if self._loading else ''
                raise BridgeError('NOT_ENOUGH_MEMORY', f'Only {free / (1 << 30):.1f} GB of memory is free; '
                                                       f'a game needs {needed:.3g} GB{also}. Close something first.')
            slots = self._shared_slots.reserve() if self._shared_slots else Slots.reserve(self._slot_bases)
            try:
                self._write_lock(lock, slots=self._names(slots))  # from now on they come back if this server is killed
            except BaseException:
                slots.release()
                raise
            return lock, slots
        except BaseException as e:
            remove(lock)
            if isinstance(e, BridgeError) and e.code == 'NO_FREE_SLOT' and (left := self.left_over()):
                games = ', '.join(f'{game["game"]} (process {game["process"]})' for game in left)
                raise BridgeError(e.code, f'{e.message} From an earlier session still running: {games}.') from None
            raise

    def _run(self, profile: Profile, command: list[str] | DirectStart, extra: dict, lock: Path, slots: Slots,
             copying: threading.Event | None, loader: dict | None = None) -> GameHandle:
        """`copying` cancels the copy of the template world; without it, there is none. `loader` is the version that mods need."""
        log = None
        try:
            prepare_run_folder(profile.run_dir)
            if copying:
                copy_world(profile.world, profile.run_dir, copying)
            game_id, folder, token = create_session(self.home, profile)
            log = (folder / 'gradle.log').open('wb')
            started_at = time.time()
            if direct := isinstance(command, DirectStart):
                env, cwd = command.environment(profile.run_dir), profile.run_dir
                command = command.command(profile.run_dir, f'-javaagent:{self.agent_jar}={folder.resolve()}', **extra)
            else:
                env, cwd = self._environment(profile, folder, extra, loader), profile.project
            try:
                build = start_in_own_console(command, cwd=cwd, env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT)
            except FileNotFoundError:
                raise BridgeError('BAD_PROFILE', f'{profile.name}: {command[0]} was not found.') from None
        except BaseException:
            if log:
                log.close()
            self._clean(profile.run_dir)
            slots.release()
            remove(lock)
            raise
        return GameHandle(game_id, folder, token, profile, build, log, slots, lock, self._stop_limit_s,
                          self._save_limit_s, started_at, direct)

    @staticmethod
    def _cannot_close(game: GameHandle) -> str | None:
        """The author may already have a world open in a game with an unknown state, so it's asked. Why it still runs."""
        if game.state_unknown and game.running() and not game.crash_report():
            try:
                game.stop()
            except BridgeError as e:
                return e.message
        return None

    @staticmethod
    def _give_up(game: GameHandle) -> None:
        """Ends what a failed or cancelled start left behind."""
        try:
            if game.phase != 'ended':
                game.end_now()
                late = read_answer(game.folder, 'game.json')  # written while Gradle was being ended
                if late and not game.pid:
                    end_process(late['pid'], late['started_ms'])
        finally:
            game.release()

    def _leave_alone(self, game: GameHandle) -> None:
        """Whatever this process is, it isn't ours to end. Its run folder and slot stay taken until it's gone."""
        pid = (read_answer(game.folder, 'game.json') or read_answer(game.folder, 'error.json') or {}).get('pid', 0)
        process = [pid, process_started_ms(pid) or 0]
        self._note(game, other=process)
        game.phase = 'foreign'
        self._foreign.append((game, process))

    @staticmethod
    def _command(profile: Profile) -> list[str]:
        program = profile.project / profile.gradle[0]
        first = str(program) if program.is_file() else profile.gradle[0]
        try:
            command = [first, *profile.gradle[1:], '-I', str(INIT_SCRIPT), profile.task]
            command_line(command)  # says so now if a part can't be passed on
            return command
        except ValueError as e:
            raise BridgeError('BAD_PROFILE', f'{profile.name}: {e}.') from None

    def _environment(self, profile: Profile, folder: Path, extra: dict, loader: dict | None) -> dict[str, str]:
        return dict(os.environ) | {
            'JAVA_HOME': str(profile.gradle_java),
            'CAKE_MINECRAFT_MCP_TASK': profile.task,
            'CAKE_MINECRAFT_MCP_AGENT': str(self.agent_jar),
            'CAKE_MINECRAFT_MCP_SESSION': str(folder.resolve()),
            'CAKE_MINECRAFT_MCP_RUN': json.dumps(extra),
            'CAKE_MINECRAFT_MCP_RECORD': str(record_path(self.home, profile).resolve()),
            'CAKE_MINECRAFT_MCP_RUN_DIR': str(profile.run_dir),
            'CAKE_MINECRAFT_MCP_LOADER': json.dumps(loader) if loader else '',
            'CAKE_MINECRAFT_MCP_ABOUT': json.dumps(about(profile)),
        }

    def _locks(self) -> list[Path]:
        try:
            return [path for path in (self.home / 'locks').iterdir() if not path.suffix]
        except FileNotFoundError:
            return []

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
                if pid := self._process_of(old):
                    raise BridgeError('LEFTOVER_GAME', f'A game from an earlier session still uses this run folder '
                                                       f'(process {pid}). Close it first.')
                self._free(lock, old)
        raise BridgeError('RUN_FOLDER_IN_USE', f'Another game already uses this run folder ({run_dir.name}).')

    def _free_after_dead_servers(self) -> None:
        """Otherwise their slots would stay taken until somebody starts a game in the same run folder."""
        for lock in self._locks():
            try:
                old = json.loads(lock.read_text(encoding='utf-8'))
                if not is_same_process(old['pid'], old['started_ms']) and not self._process_of(old):
                    self._free(lock, old)
            except (OSError, ValueError, KeyError, TypeError):
                pass  # only whoever wants this run folder has to know

    def _free(self, lock: Path, old: dict) -> None:
        shared = self._slots_of_other_games(lock, old)
        Slots.release_of_dead([Path(p) for p in old.get('slots', []) if p not in shared], old['pid'])
        try:
            if json.loads(lock.read_text(encoding='utf-8')) != old:
                return  # another server was faster and has the run folder now
        except (OSError, ValueError):
            return
        remove(lock)

    def _slots_of_other_games(self, lock: Path, old: dict) -> set[str]:
        """With more than two games, all of a server's games hold the same slots, until the last one has ended."""
        found = set()
        for other in self._locks():
            try:
                its = json.loads(other.read_text(encoding='utf-8'))
                if other != lock and (its['pid'], its['started_ms']) == (old['pid'], old['started_ms']) and self._process_of(its):
                    found.update(its.get('slots', []))
            except (OSError, ValueError, KeyError, TypeError):
                pass
        return found

    @staticmethod
    def _names(slots: Slots) -> list[str]:
        return [str(path.resolve()) for path in slots.paths]

    @staticmethod
    def _write_lock(lock: Path, **more) -> None:
        """Who holds the run folder, and what to look for if that server is gone."""
        me = os.getpid()
        write_whole(lock, json.dumps({'pid': me, 'started_ms': process_started_ms(me)} | more).encode())

    def _note(self, game: GameHandle, /, **more) -> None:
        self._write_lock(game._lock, folder=str(game.folder.resolve()), slots=self._names(game._slots),
                         build=[game._build.pid, process_started_ms(game._build.pid)], **more)

    @staticmethod
    def _process_of(old: dict) -> int | None:
        """What still runs of the game this lock was for. The build comes last: it's no use to the author."""
        if 'folder' not in old:
            return None
        file, game = Path(old['folder']) / 'game.json', None
        for _ in range(10):
            if (game := read_answer(file.parent, file.name)) or not file.exists():
                break
            time.sleep(0.1)
        known = [[game['pid'], game['started_ms']]] if game else []
        for pid, started_ms in known + [old[key] for key in ('game', 'other', 'build') if key in old]:
            if started_ms and is_same_process(pid, started_ms):
                return pid
        return None

    def _wait_until_ready(self, game: GameHandle, open_world: bool, quick_play: bool) -> None:
        self._note(game)
        waits_at, waits_since = None, 0.0  # the screen that shows instead of the world
        limit_s = game.profile.start_timeout_s
        end, crashed_at, look_at = time.monotonic() + limit_s, None, 0.0
        while time.monotonic() < end:
            if game.cancel.is_set():
                raise BridgeError('START_CANCELLED', f'The start of {game.game_id} was cancelled.')
            if not game.pid:
                if error := read_answer(game.folder, 'error.json'):
                    game.attach(error)  # the game itself may run well, but nobody could control it
                    if not game.running():
                        game.finish()
                        if game.crashed:
                            raise game.early_end_error()
                    raise BridgeError(error['code'], error['message'])
                elif info := read_answer(game.folder, 'game.json'):
                    game.attach(info)
                    self._note(game, game=game.identity)
            if not game.running() and (game.pid or game._build.poll() is not None):
                game.finish()
                raise self._loader_too_old(game) or game.early_end_error()
            if time.monotonic() >= look_at:
                look_at = time.monotonic() + REFUSED_CHECK_S
                if refused := game.refused_mods():
                    raise refused
            if report := game.crash_report():
                crashed_at = crashed_at or time.monotonic()
                if time.monotonic() - crashed_at > CRASH_WINDOW_S:
                    raise crash_error(game.game_id, report, ' while loading')
            elif game.pid:
                status = self._status_if_any(game)
                if status.get('state') in ({'in_world'} if open_world else READY):
                    return
                if open_world and not quick_play and status.get('state') == 'title':
                    game.call('open_world')
                    quick_play = True
                screen = status.get('screen') if status.get('state') in READY else None
                if screen != waits_at:
                    waits_at, waits_since = screen, time.monotonic()
                elif screen and open_world and time.monotonic() - waits_since > WORLD_WAIT_S:
                    raise BridgeError('WORLD_NOT_OPENED', f'The game has shown {screen} for {WORLD_WAIT_S} s instead of the world. '
                                                          f'If it asks something, only the author can answer: ask them to open '
                                                          f'the template world once in this version.')
            game.cancel.wait(0.25)
        if not game.state_unknown:
            raise BridgeError('START_TIMEOUT', f'The game showed no screen within {limit_s:g} s.')

    @staticmethod
    def _loader_too_old(game: GameHandle) -> BridgeError | None:
        """The init script ended the build because it couldn't give the project a newer loader."""
        old = read_text(game.folder / 'loader_too_old')
        return loader_too_old(game.added['loader'], old, 'The bridge can\'t change it in this project, so the author has to.') if old else None

    @staticmethod
    def _status_if_any(game: GameHandle) -> dict:
        """Empty while the game is busy, or if it ended just now."""
        try:
            return game.ask_status()
        except BridgeError as e:
            if e.code not in ('GAME_NOT_RESPONDING', 'NOT_RUNNING', 'GAME_CRASHED'):
                raise
            return {}

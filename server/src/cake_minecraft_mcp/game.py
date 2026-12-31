"""One running game: talks to it, stops it, and finds out how it ended."""
import re
import subprocess
import threading
import time
from pathlib import Path

from . import client
from .client import BridgeError, ConnectionLost
from .files import remove
from .gamelog import NewErrors
from .latestlog import LatestLog
from .modsfolder import clean
from .profile import Profile
from .slots import Slots
from .system import end_own_console, end_process, is_same_process, process_started_ms, watch_process

BUILD_END_S = 30  # Gradle may still have work to do after the game
PATIENCE_S = 10  # after Ctrl+C, before Gradle is ended by force
DYING_S = 5  # a game whose web server is gone ends within this time, or it hangs
REPORT_LINES = 15
LOG_LINES = 15
LONGEST_LINE = 300
REFUSED = re.compile(r'Incompatible mods found!|Error during pre-loading phase: ')  # Fabric, NeoForge
UNKNOWN_STATE = "The game runs, but the bridge can't tell its state: this version has no name for something it needs."


class GameHandle:
    """Its methods may be called from several threads."""

    def __init__(self, game_id: str, folder: Path, token: str, profile: Profile, build: subprocess.Popen, log,
                 slots: Slots, lock: Path, stop_limit_s: float, save_limit_s: float, started_at: float,
                 direct: bool = False):
        self.game_id = game_id
        self.folder = folder
        self.profile = profile  # as it was at the start: the file may change or go while the game runs
        self.pid = 0
        self.phase = 'starting'  # then 'running', and 'ended' once everything is free again; 'foreign' if it isn't ours
        self.cancel = threading.Event()  # for the start only
        self.errors = NewErrors(folder / 'gradle.log')  # has the game's output, and unlike latest.log only this game's
        self.log = LatestLog(profile.run_dir / 'logs/latest.log')
        self.acting = threading.Lock()  # one action after the other
        self.action_position = 0  # where the log was before the last one
        self.reading_chat = threading.Lock()
        self.chat_position = 0  # where the last reading of the chat ended
        self.added: dict = {}  # mods that are there for this start only
        self.exit_code: int | None = None  # the game's own; None while it runs or if nobody could read it
        self._call = lambda port, operation, args, limit_s: client.call(port, token, operation, args, limit_s)  # keeps the token out of vars()
        self._port = 0
        self._started_ms = 0
        self._started_at = started_at
        self._watch = None
        self._build = build  # the game itself if it was started without Gradle
        self._direct = direct
        self._log = log
        self._slots = slots
        self._lock = lock
        self._stop_limit_s = stop_limit_s
        self._save_limit_s = save_limit_s
        self.cannot_stop: str | None = None  # why this version has no way to close the game normally
        self._state = ''  # the last one the agent told
        self._world_open = False  # or nobody knows
        self._forced = False
        self._end: dict = {'state': 'not_running'}
        self._stopping = threading.Lock()
        self._finishing = threading.RLock()

    def __repr__(self) -> str:
        return f'<GameHandle {self.game_id} pid {self.pid}>'

    def attach(self, game: dict) -> None:
        """Remembers the process that wrote this answer, if it's really that one."""
        pid, started_ms = game['pid'], game['started_ms']
        actual = process_started_ms(pid)
        if actual is not None and not is_same_process(pid, started_ms):
            raise BridgeError('NOT_OUR_GAME', f'Process {pid} is not the game that answered. It was left alone, and its '
                                              f'run folder stays reserved while it runs.')
        self._watch = watch_process(pid, started_ms)  # None if it has ended since
        self.pid, self._port, self._started_ms = pid, game.get('port', 0), started_ms

    def running(self) -> bool:
        return self._watch is not None and self._watch.exit_code() is None

    @property
    def crashed(self) -> bool:
        return self._end['state'] == 'crashed'

    @property
    def state_unknown(self) -> bool:
        return self._state == 'unknown'

    @property
    def identity(self) -> list[int]:
        return [self.pid, self._started_ms]

    def check_running(self) -> None:
        if not self.running():
            self.finish()
            raise self.end_error()

    def call(self, operation: str, **args) -> dict:
        return self._ask(operation, args, limit_s=180 if operation == 'play' else 60)  # play takes up to 135 s, holding a key 10 s of the game's time

    def _ask(self, operation: str, args: dict, limit_s: float = 30) -> dict:
        self.check_running()
        try:
            return self._call(self._port, operation, args, limit_s)
        except BridgeError as e:
            # Closed or crashed during the call: the connection breaks a moment before the process ends
            if self._wait_for_exit(DYING_S if isinstance(e, ConnectionLost) else 0):
                self.finish()
                raise self.end_error() from None
            raise

    def status(self) -> dict:
        if self.phase == 'starting':
            return {'state': 'starting'}
        try:
            return self.ask_status()
        except BridgeError as e:
            if self.phase == 'ended':
                return dict(self._end)
            if e.code == 'GAME_NOT_RESPONDING':
                return {'state': 'not_responding'}
            raise

    def ask_status(self, limit_s: float = 30) -> dict:
        self._world_open = True  # until the game says otherwise: the author may have opened one since the last answer
        status = self._ask('status', {}, limit_s)
        self._state = status.get('state')
        self._world_open = self._state in ('in_world', 'loading_world', 'unknown') or status.get('singleplayer') is not False
        for missing in status.get('not_available', []):
            if missing['operation'] == 'stop':
                self.cannot_stop = missing['why']
        return status

    def progress(self) -> str:
        """For whoever waits for the start."""
        if self.state_unknown:
            return UNKNOWN_STATE
        if self.pid:
            return 'The game is loading.'
        lines = self._last_log_lines(1)
        return f'Log: {lines[0][:120]}' if lines else 'Java is starting.' if self._direct else 'Gradle is starting.'

    def stop(self) -> bool:
        """Returns True if the game closed by itself, False if it had to be ended."""
        with self._stopping:
            if not self.running():
                self.finish()
                return not self._forced
            closed = self._ask_to_stop()
            if self.cannot_stop and self.running():
                raise BridgeError('NOT_ON_THIS_VERSION', f'This version can\'t be asked to close ({self.cannot_stop.rstrip(".")}). '
                                                         f'{self.game_id} keeps running, because a world may be open. '
                                                         f'Ask the author to close it.')
            if not closed:
                self._forced = end_process(self.pid, self._started_ms)
                if not self._forced and self.running():
                    raise BridgeError('STOP_FAILED', f'{self.game_id} (process {self.pid}) could not be ended.')
            self.finish()
            return not self._forced

    def _ask_to_stop(self) -> bool:
        """Asks until the game has heard it, then gives it the same time again to close. False if it's still there."""
        begin = time.monotonic()
        while (left_s := begin + self._close_limit_s() - time.monotonic()) > 0:
            try:
                self.ask_status(left_s)
            except BridgeError:
                pass  # busy, frozen or broken: it may still be able to close
            if self.cannot_stop:
                return False
            try:
                self._ask('stop', {}, left_s)
                return self._wait_for_exit(self._close_limit_s())
            except BridgeError as e:
                if e.code == 'NOT_ON_THIS_VERSION':
                    self.cannot_stop = e.message
                    return False
                if self._wait_for_exit(min(0.5, left_s)):
                    return True
        return not self.running()

    def _close_limit_s(self) -> float:
        return max(self._save_limit_s, self._stop_limit_s) if self._world_open else self._stop_limit_s

    def _wait_for_exit(self, limit_s: float) -> bool:
        end = time.monotonic() + limit_s
        while self.running():
            if time.monotonic() >= end:
                return False
            time.sleep(0.05)
        return True

    def end_now(self) -> None:
        """Without asking the game: for a start that failed or was cancelled."""
        self._forced = True
        if self.running():
            end_process(self.pid, self._started_ms)
        end_own_console(self._build, PATIENCE_S)
        self._note_end(False)

    def finish(self) -> None:
        """After the game is gone: lets Gradle end, finds out what happened, then frees everything."""
        with self._finishing:
            if self.phase == 'ended':
                return
            try:
                try:
                    self._build.wait(timeout=BUILD_END_S)
                    build_ended = True
                except subprocess.TimeoutExpired:
                    end_own_console(self._build, PATIENCE_S)
                    build_ended = False
                self._note_end(build_ended)
            finally:  # also after Ctrl+C
                self.release()

    def release(self) -> None:
        with self._finishing:
            if self.phase == 'ended':
                return
            self.phase = 'ended'
            try:
                if self._watch:
                    self._watch.close()
                self._log.close()
                clean(self.profile.run_dir)
            except OSError:
                pass  # the next start in this run folder tries again
            finally:
                try:
                    self._slots.release()
                finally:
                    remove(self._lock)

    def _note_end(self, build_ended: bool) -> None:
        if self._watch:
            self.exit_code = self._watch.exit_code()
        elif self._direct:
            self.exit_code = self._build.returncode
        elif build_ended:  # Gradle has its own exit code, but its log has the game's
            code = re.search(r'finished with non-zero exit value (-?\d+)', self._read_log())
            self.exit_code = int(code[1]) if code else 0 if self._build.returncode == 0 else None
        report = self.crash_report()
        failed = self.exit_code not in (0, None) if self._watch else self._task_failed()
        if report:
            self._end = {'state': 'crashed', 'exit_code': self.exit_code, 'crash_report': str(report),
                         'first_lines': _first_lines(report)}
        elif failed and not self._forced:
            self._end = {'state': 'crashed', 'exit_code': self.exit_code, 'crash_report': None,
                         'last_log_lines': self._last_log_lines(LOG_LINES)}

    def _task_failed(self) -> bool:
        """The game's Java ran and failed. A compiler error looks different."""
        if self._direct:
            return self.exit_code not in (0, None)
        log = self._read_log()
        return f"Execution failed for task '{self.profile.task}'" in log and 'finished with non-zero exit value' in log

    def crash_report(self) -> Path | None:
        """The newest one from this run: of the game, of a loader, or of Java itself."""
        found = []
        for path in [*self.profile.run_dir.glob('crash-reports/*.txt'), *self.profile.run_dir.glob('hs_err_pid*.log')]:
            try:
                if (changed := path.stat().st_mtime) >= self._started_at:
                    found.append((changed, path))
            except OSError:
                pass  # removed meanwhile
        return max(found)[1] if found else None

    def end_error(self, when: str = '') -> BridgeError:
        """How the game ended, as an error for whoever still wanted something from it."""
        if not self.crashed:
            return BridgeError('NOT_RUNNING', f'{self.game_id} is no longer running.')
        if report := self._end['crash_report']:
            return crash_error(self.game_id, Path(report), when)
        return BridgeError('GAME_CRASHED', f'{self.game_id} ended{when} with exit code {self.exit_code} and wrote no crash '
                                           f'report. Last lines of gradle.log:\n' + '\n'.join(self._end['last_log_lines']))

    def refused_mods(self) -> BridgeError | None:
        """What the loader says if mods don't fit. Fabric then waits in a window of its own."""
        log = self._read_log()
        if not (found := REFUSED.search(log)):
            return None
        lines = []
        for line in log[found.end():].splitlines():
            if lines and re.match(r'\s+at |\[', line) or len(lines) > LOG_LINES:
                break
            if line.strip() and 'FormattedException' not in line:
                lines.append(line.strip()[:LONGEST_LINE])
        for entry in self.added.get('missing', []):
            lines.append(f'Not found on Modrinth: {entry["mod"]}, which {entry["needed_by"]} needs. {entry["why"]}')
        return BridgeError('MODS_REFUSED', f'{self.game_id} did not load: the mods don\'t fit. The loader says:\n' + '\n'.join(lines))

    def early_end_error(self) -> BridgeError:
        """Why there is no game to use. Only after finish()."""
        if refused := self.refused_mods():
            return refused
        if self.crashed:
            return self.end_error(' while loading')
        code = 'BUILD_FAILED' if 'BUILD FAILED' in self._read_log() else 'GAME_ENDED_EARLY'
        return BridgeError(code, 'The run ended before the game was ready. Last lines of gradle.log:\n'
                           + '\n'.join(self._last_log_lines(LOG_LINES)))

    def _read_log(self) -> str:
        try:
            return (self.folder / 'gradle.log').read_text(encoding='utf-8', errors='replace')
        except OSError:
            return ''

    def _last_log_lines(self, count: int) -> list[str]:
        return [line[:LONGEST_LINE] for line in self._read_log()[-20_000:].splitlines() if line.strip()][-count:]


def _first_lines(report: Path) -> list[str]:
    try:
        lines = report.read_text(encoding='utf-8', errors='replace').splitlines()
    except OSError:
        return []
    return [line[:LONGEST_LINE] for line in lines if line.strip()][:REPORT_LINES]


def crash_error(game_id: str, report: Path, when: str) -> BridgeError:
    lines = '\n'.join(_first_lines(report))
    return BridgeError('GAME_CRASHED', f'{game_id} crashed{when}. Crash report: {report}\n{lines}', crash_report=str(report))

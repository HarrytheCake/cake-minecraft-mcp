"""Starts without Gradle: with the Java command of the last normal start, which bridge.init.gradle recorded."""
import json
import os
import re
import shutil
import threading
from collections.abc import Sequence
from dataclasses import replace
from pathlib import Path

from .client import BridgeError
from .profile import Profile

NOT_COPIED = shutil.ignore_patterns('saves', 'logs', 'crash-reports', 'screenshots', 'backups', 'hs_err_pid*', '*.before-bridge')
MADE_FROM = 'cake-minecraft-mcp-copy.json'  # in the run folder of a copy


def record_path(home: Path, profile: Profile) -> Path:
    return home / 'commands' / f'{profile.name}.json'


def in_copy(home: Path, profile: Profile, copy: int) -> Profile:
    """The same project with a run folder of its own. 0 is the project's."""
    return replace(profile, run_dir=home / 'copies' / f'{profile.name}-{copy}') if copy else profile


def about(profile: Profile) -> dict:
    """What a recorded command or a copy is good for."""
    return {'project': os.path.normcase(profile.project), 'gradle': profile.gradle, 'task': profile.task, 'mc_version': profile.mc_version,
            'loader': profile.loader, 'names': profile.names, 'run_dir': os.path.normcase(profile.run_dir)}


def copy_run_folder(original: Profile, run_dir: Path, cancel: threading.Event) -> None:
    """Mods, settings and scripts, but no worlds. Only once: what a test changes there stays."""
    if run_dir == original.run_dir:
        return
    now = {key: value for key, value in about(original).items() if key in ('project', 'mc_version', 'loader', 'run_dir')}
    if run_dir.exists():
        try:
            then = json.loads((run_dir / MADE_FROM).read_text(encoding='utf-8'))
        except (OSError, ValueError):
            then = None
        if then != now:
            of = f'Minecraft {then["mc_version"]} {then["loader"]} of {then["project"]}' if isinstance(then, dict) and then.keys() == now.keys() else 'something unknown'
            raise BridgeError('COPY_OF_SOMETHING_ELSE', f'{run_dir} was copied from {of}. Use another number for `copy`, or ask the author to delete that folder.')
        return

    def copy_file(source: str, to: str) -> str:
        if cancel.is_set():
            raise BridgeError('START_CANCELLED', 'The start was cancelled while the run folder was copied.')
        return shutil.copy2(source, to)

    half = run_dir.with_name(run_dir.name + '.half')
    shutil.rmtree(half, ignore_errors=True)
    if original.run_dir.is_dir():
        shutil.copytree(original.run_dir, half, copy_function=copy_file,
                        ignore=lambda folder, names: NOT_COPIED(folder, names) if Path(folder) == original.run_dir else ())
    else:
        half.mkdir(parents=True)
    (half / MADE_FROM).write_text(json.dumps(now), encoding='utf-8')
    half.rename(run_dir)


def _exists(path: str) -> bool:
    """Java can use paths that are too long for Python on Windows."""
    return os.path.exists(path) or os.name == 'nt' and os.path.exists('\\\\?\\' + path)


class DirectStart:
    """`profile` is the one with the project's own run folder, also for a copy."""

    def __init__(self, home: Path, profile: Profile):
        def bad(why: str) -> BridgeError:
            return BridgeError('NO_RECORDED_START', f'{profile.name} can\'t start without Gradle: {why}. Start it normally once and '
                                                    f'close it with mc_stop.')
        try:
            data = json.loads(record_path(home, profile).read_text(encoding='utf-8'))
            self._java, self._java_args, self._class_path = data['java'], data['java_args'], data['class_path']
            self._main, self._main_args = data['main'], data['main_args']
            self._original, self._environment, then = data['folder'], data['environment'], json.loads(data['about'])
        except FileNotFoundError:
            raise bad('it never ran to its end with Gradle') from None
        except (OSError, ValueError, KeyError, TypeError, AttributeError):
            raise bad('what was recorded of its last start can\'t be read') from None
        if other := [key for key, value in about(profile).items() if then.get(key) != value]:
            raise bad(f'the profile has another {" and ".join(other)} now')
        self._besides_heap = 0.5 if profile.mc_version.startswith('1.12') else 1.0  # measured: 0.3 and 0.6 to 0.9
        for path in [self._java, *filter(None, self._class_path.split(os.pathsep))]:
            if not path.endswith('*') and not _exists(path):
                raise bad(f'{path} is gone since')

    def size_gb(self, jvm_args: Sequence[str]) -> float | None:
        """About what the game will take: its largest heap and what Java and the game need besides. None if the heap has no limit."""
        heap = None
        for arg in [*self._java_args, *jvm_args]:  # the last one counts
            if found := re.fullmatch(r'(?:-Xmx|-XX:MaxHeapSize=)(\d+)([kKmMgGtT]?)', arg):
                heap = int(found[1]) * 1024 ** ' kmgt'.index(found[2].lower() or ' ') / (1 << 30)
        return heap and heap + self._besides_heap

    def loader_version(self, name: str) -> str | None:
        """From the class path, where the file is called like fabric-loader-0.18.6.jar."""
        found = re.search(rf'[\\/]{re.escape(name)}-(\d+(?:\.\d+)+)[^\\/]*\.jar', self._class_path)
        return found and found[1]

    def _moved(self, text: str, run_dir: Path) -> str:
        """Names the new run folder wherever the old one is named."""
        old = self._original.rstrip('\\/')
        for form in {old, old.replace('\\', '/')}:
            text = re.sub(re.escape(form) + r'(?![^\\/;"])', lambda _: str(run_dir), text, flags=re.IGNORECASE if os.name == 'nt' else 0)
        return text

    def command(self, run_dir: Path, agent: str, jvm_args: Sequence[str], args: Sequence[str]) -> list[str]:
        jvm, own = ([self._moved(arg, run_dir) for arg in part] for part in (self._java_args, self._main_args))
        return [self._java, *jvm, agent, *jvm_args, self._main, *own, *args]

    def environment(self, run_dir: Path) -> dict[str, str]:
        """The class path goes here: with it, a command can be longer than Windows allows."""
        own = {name: self._moved(value, run_dir) for name, value in self._environment.items()}
        rest = {name: value for name, value in os.environ.items() if name.upper() != 'CLASSPATH'}
        return rest | own | ({'CLASSPATH': self._class_path} if self._class_path else {})

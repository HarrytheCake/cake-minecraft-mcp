"""Starts without Gradle: with the Java command of the last normal start, which bridge.init.gradle recorded."""
import json
import os
import re
import shutil
from collections.abc import Sequence
from dataclasses import replace
from pathlib import Path

from .client import BridgeError
from .profile import Profile

NOT_COPIED = shutil.ignore_patterns('saves', 'logs', 'crash-reports', 'screenshots', 'backups', 'hs_err_pid*', '*.before-bridge')


def record_path(home: Path, profile: Profile) -> Path:
    return home / 'commands' / f'{profile.name}.json'


def in_copy(home: Path, profile: Profile, copy: int) -> Profile:
    """The same project with a run folder of its own. 0 is the project's."""
    return replace(profile, run_dir=home / 'copies' / f'{profile.name}-{copy}') if copy else profile


def copy_run_folder(original: Path, run_dir: Path) -> None:
    """Mods, settings and scripts, but no worlds. Only once: what a test changes there stays."""
    if run_dir == original or run_dir.exists():
        return
    half = run_dir.with_name(run_dir.name + '.half')
    shutil.rmtree(half, ignore_errors=True)
    if original.is_dir():
        shutil.copytree(original, half, ignore=NOT_COPIED)
    else:
        half.mkdir(parents=True)
    half.rename(run_dir)


def _exists(path: str) -> bool:
    """Java can use paths that are too long for Python on Windows."""
    return os.path.exists(path) or os.name == 'nt' and os.path.exists('\\\\?\\' + path)


class DirectStart:
    def __init__(self, home: Path, profile: Profile):
        def bad(why: str) -> BridgeError:
            return BridgeError('NO_RECORDED_START', f'{profile.name} can\'t start without Gradle: {why}. Start it normally once and '
                                                    f'close it with mc_stop.')
        try:
            data = json.loads(record_path(home, profile).read_text(encoding='utf-8'))
            self._java, self._java_args, self._class_path = data['java'], data['java_args'], data['class_path']
            self._main, self._main_args = data['main'], data['main_args']
            self._original, self._environment, task = data['folder'], data['environment'], data['task']
            for own in [data['own_agent'], *data['own_java_args']]:  # only for that one start; Loom tells some twice
                self._java_args.remove(own)
            self._java_args = [arg for arg in self._java_args if arg != data['own_agent']]
            for own in data['own_main_args']:
                self._main_args.remove(own)
        except FileNotFoundError:
            raise bad('it never ran to its end with Gradle') from None
        except (OSError, ValueError, KeyError, TypeError, AttributeError):
            raise bad('what was recorded of its last start can\'t be read') from None
        if task != profile.task:
            raise bad('the profile has another task now')
        for path in [self._java, *filter(None, self._class_path.split(os.pathsep))]:
            if not path.endswith('*') and not _exists(path):
                raise bad(f'{path} is gone since')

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

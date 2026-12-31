"""How to start one mod project. Profiles hold local paths, so they stay outside every repo."""
import re
import tomllib
from dataclasses import MISSING, dataclass, fields, replace
from pathlib import Path

from .client import BridgeError

# A package or class with at least one dot in its name. Java's own classes could do anything on this PC.
CALLABLE = re.compile(r'(?!(java|javax|sun|jdk|com\.sun)\b)[\w$]+(\.[\w$]+)+\.?')


@dataclass(frozen=True)
class Profile:
    name: str
    project: Path
    gradle: list[str]
    task: str
    mc_version: str
    loader: str
    names: str
    gradle_java: Path
    run_dir: Path
    start_timeout_s: int = 900
    quiet_start: bool = True
    ignore_input: bool = False
    allow_other_worlds: bool = False  # by the profile alone: an agent must not lift this limit
    allow_mods: bool = False  # an agent may add mods from Modrinth: they are programs, so by the profile alone, too
    world: Path | None = None
    allowed_jvm_args: tuple[str, ...] = ()
    allowed_calls: tuple[str, ...] = ()  # packages or classes; by the profile alone, too
    probe_click: tuple[int, int] = (0, 0)
    probe_screen: str = ''

    @property
    def options(self) -> dict[str, bool]:
        """What the agent in the game has to know."""
        return {name: getattr(self, name) for name in ('quiet_start', 'ignore_input', 'allow_other_worlds')}

    @staticmethod
    def load(path: Path) -> 'Profile':
        path = Path(path)

        def bad(why: str) -> BridgeError:
            return BridgeError('BAD_PROFILE', f'{path.name}: {why}')

        try:
            data = tomllib.loads(path.read_text(encoding='utf-8'))
        except OSError:
            raise bad("can't be read") from None
        except ValueError as e:
            raise bad(str(e)) from None
        data.setdefault('name', path.stem)
        known = {f.name: f for f in fields(Profile)}
        if unknown := sorted(set(data) - set(known)):
            raise bad(f'unknown entry {unknown[0]}')
        for name, field in known.items():
            if name not in data:
                if field.default is MISSING:
                    raise bad(f'{name} is missing')
                continue
            value = data[name]
            if name == 'gradle':
                ok = isinstance(value, list) and value and all(isinstance(v, str) for v in value)
            elif name == 'probe_click':
                ok = isinstance(value, list) and len(value) == 2 and all(type(v) is int for v in value)
                data[name] = tuple(value) if ok else value
            elif name == 'allowed_jvm_args':  # an empty beginning would allow everything
                ok = isinstance(value, list) and all(isinstance(v, str) and v for v in value)
                data[name] = tuple(value) if ok else value
            elif name == 'allowed_calls':
                ok = isinstance(value, list) and all(isinstance(v, str) and CALLABLE.fullmatch(v) for v in value)
                data[name] = tuple(v.rstrip('.') for v in value) if ok else value
            elif name == 'start_timeout_s':
                ok = type(value) is int and value > 0
            elif field.type is bool:
                ok = isinstance(value, bool)
            elif name == 'name':  # becomes part of a folder's name
                ok = isinstance(value, str) and re.fullmatch(r'[^<>:"/\\|?*\x00-\x1f]+', value) and value.strip('. ') == value
            else:
                ok = isinstance(value, str) and value
            if not ok:
                raise bad(f'{name} has a wrong value' + ('. It must be a list of packages or classes with a dot in the name, such as '
                                                         '"com.example", and none of Java itself' if name == 'allowed_calls' else ''))
        if not re.fullmatch(r'(:[^:]+)+', data['task']):
            raise bad('task must be the full path of the task, such as ":runClient" or ":fabric:runClient"')
        project = Path(data['project']).resolve()
        run_dir = (project / data['run_dir']).resolve()
        if run_dir == project or not run_dir.is_relative_to(project):
            raise bad('run_dir must be a folder inside the project')
        if 'world' in data:
            data['world'] = project / data['world']
        return Profile(**data | {'project': project, 'run_dir': run_dir, 'gradle_java': Path(data['gradle_java'])})


def _files(folder: Path) -> dict[str, Path]:
    return {path.stem: path for path in sorted(folder.glob('*.toml'))}


def load_by_name(folder: Path, name: str) -> Profile:
    """Only a name from the folder's own list works, so a caller can't point at any other file."""
    files = _files(folder)
    if name not in files:
        known = f'Known: {", ".join(files)}.' if files else f'There are no profiles yet. Put one in {folder}.'
        raise BridgeError('UNKNOWN_PROFILE', f'There is no profile with this name. {known}')
    return replace(Profile.load(files[name]), name=name)


def list_profiles(folder: Path) -> list[dict]:
    found = []
    for name in _files(folder):
        try:
            profile = load_by_name(folder, name)
            found.append({'name': name, 'minecraft': profile.mc_version, 'loader': profile.loader} | ({'allow_mods': True} if profile.allow_mods else {}))
        except BridgeError as e:
            found.append({'name': name, 'problem': str(e)})
    return found

"""How to start one mod project. Profiles hold local paths, so they stay outside every repo."""
import tomllib
from dataclasses import MISSING, dataclass, fields
from pathlib import Path

from .client import BridgeError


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
    probe_click: tuple[int, int] = (0, 0)
    probe_screen: str = ''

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
            elif name == 'start_timeout_s':
                ok = type(value) is int and value > 0
            else:
                ok = isinstance(value, str) and value
            if not ok:
                raise bad(f'{name} has a wrong value')
        project = Path(data['project']).resolve()
        run_dir = (project / data['run_dir']).resolve()
        if run_dir == project or not run_dir.is_relative_to(project):
            raise bad('run_dir must be a folder inside the project')
        return Profile(**data | {'project': project, 'run_dir': run_dir, 'gradle_java': Path(data['gradle_java'])})

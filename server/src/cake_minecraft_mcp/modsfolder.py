"""Mods in a run folder for the time of one start, and the loader version that all mods there need."""
import hashlib
import io
import json
import re
import shutil
import tomllib
import zipfile
from collections.abc import Callable, Iterable, Sequence
from pathlib import Path

from .files import remove, write_whole
from .modrinth import ModFile

OURS = 'cake-minecraft-mcp-mods.json'  # in the run folder: which files came from here
# Its mod ID, its file's name without the version, and where its versions are listed
LOADERS = {'fabric': ('fabricloader', 'fabric-loader', 'https://meta.fabricmc.net/v2/versions/loader'),
           'neoforge': ('neoforge', 'neoforge', 'https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge')}
LARGEST_METADATA = 1 << 20


def takes_release_jars(mc_version: str, loader: str) -> bool:
    """Forge's mods had other names inside than a dev client until 1.20.6, and NeoForge's on 1.20.1. Fabric translates them."""
    number = tuple(map(int, re.findall(r'\d+', mc_version)[:3]))
    return loader == 'fabric' or number >= ((1, 20, 2) if loader == 'neoforge' else (1, 20, 6))


def clean(run_dir: Path) -> None:
    """Takes out what `install` put there, unless somebody has changed it since."""
    try:
        ours = json.loads((run_dir / OURS).read_text(encoding='utf-8'))
    except (OSError, ValueError):
        return
    for name, sha512 in ours.items():
        path = run_dir / 'mods' / Path(name).name
        remove(path.with_name(path.name + '.part'))
        if path.is_file() and _sha512(path) == sha512:
            remove(path)
    remove(run_dir / OURS)


def install(run_dir: Path, files: Sequence[ModFile], paths: Sequence[Path], loader: str) -> list[dict]:
    """Adds these to the author's own mods, which stay as they are. Returns the ones that were there already."""
    folder = run_dir / 'mods'
    folder.mkdir(parents=True, exist_ok=True)
    there = {mod: path.name for path in _jars(folder) for mod in facts(path, loader)[0]}
    names = {path.name.lower(): path.name for path in folder.iterdir()}
    new, already = [], []
    for file, path in zip(files, paths):
        own = names.get(file.name.lower()) or next((there[mod] for mod in sorted(facts(path, loader)[0]) if mod in there), None)
        if own:
            already.append({'mod': file.mod, 'file': own})
        else:
            new.append((file, path))
    if new:
        write_whole(run_dir / OURS, json.dumps({file.name: file.sha512 for file, _ in new}).encode())  # first, so nothing is left over
        for file, path in new:
            part = folder / f'{file.name}.part'
            shutil.copyfile(path, part)
            part.replace(folder / file.name)
    return already


def loader_needed(run_dir: Path, loader: str, read: Callable[[str], bytes]) -> dict | None:
    """The lowest version of the loader that every mod in the run folder takes, if any mod asks for one."""
    if loader not in LOADERS:
        return None
    name, _, address = LOADERS[loader]
    lowest, by = None, ''
    for path in _jars(run_dir / 'mods'):
        for bound in facts(path, loader)[1]:
            if lowest is None or numbers(bound) > numbers(lowest):
                lowest, by = bound, path.name
    if lowest is None:
        return None
    try:  # a mod may ask for 0.19, which never was a version
        answer = json.loads(read(address))
        versions = [entry['version'] for entry in answer] if loader == 'fabric' else answer['versions']
    except (OSError, ValueError, KeyError, TypeError):
        versions = []
    fitting = [version for version in versions if numbers(version) >= numbers(lowest)]
    return {'name': name, 'at_least': min(fitting, key=lambda v: ('-' in v, numbers(v)), default=lowest), 'needed_by': by}


def numbers(version: str) -> tuple[int, ...]:
    found = [int(number) for number in re.match(r'[\d.]*', version)[0].split('.') if number]
    while found and not found[-1]:
        found.pop()
    return tuple(found)


def facts(jar: Path | io.BytesIO, loader: str, depth: int = 0) -> tuple[set[str], list[str]]:
    """The IDs of a jar's mods, without those of the jars inside, and the lowest loader versions that all of them ask for."""
    ids, bounds, inner = set(), [], []
    try:
        with zipfile.ZipFile(jar) as archive:
            try:
                ids, bounds, inner = (_fabric if loader == 'fabric' else _forge)(archive, loader)
            except (KeyError, ValueError, TypeError, AttributeError):
                pass  # a library, or metadata that only the loader can judge
            for name in inner if depth < 3 else ():
                try:
                    bounds += facts(io.BytesIO(archive.read(name)), loader, depth + 1)[1]
                except KeyError:
                    pass
    except (OSError, zipfile.BadZipFile, NotImplementedError, RuntimeError):
        pass
    return ids, bounds


def _text(archive: zipfile.ZipFile, name: str) -> str:
    with archive.open(name) as file:
        return file.read(LARGEST_METADATA).decode('utf-8-sig', errors='replace')


def _fabric(archive: zipfile.ZipFile, loader: str) -> tuple[set[str], list[str], list[str]]:
    data = json.loads(_text(archive, 'fabric.mod.json'), strict=False)
    inner = [entry['file'] for entry in data.get('jars', [])]
    return {data['id'], *data.get('provides', [])}, list(filter(None, [fabric_bound(data.get('depends', {}).get('fabricloader', '*'))])), inner


def _forge(archive: zipfile.ZipFile, loader: str) -> tuple[set[str], list[str], list[str]]:
    names = set(archive.namelist())
    inner = [entry['path'] for entry in json.loads(_text(archive, 'META-INF/jarjar/metadata.json'))['jars']] \
        if 'META-INF/jarjar/metadata.json' in names else []
    ids, bounds = set(), []
    if own := next((name for name in (f'META-INF/{loader}.mods.toml', 'META-INF/mods.toml') if name in names), None):
        data = tomllib.loads(_text(archive, own))
        ids = {mod['modId'] for mod in data.get('mods', [])}
        needs = data.get('dependencies', {})
        for need in (entry for group in (needs.values() if isinstance(needs, dict) else ()) for entry in group):
            if need.get('modId') == loader and need.get('type', 'required') == 'required' and need.get('mandatory', True):
                bounds += filter(None, [maven_bound(need.get('versionRange', ''))])
    return ids, bounds, inner


def fabric_bound(rule: str | Iterable[str]) -> str | None:
    """Of alternatives, the easiest one counts."""
    lowest = []
    for alternative in [rule] if isinstance(rule, str) else rule:
        found = re.findall(r'(?:^|\s)(?:>=|>|=|~|\^)?\s*(\d[\w.+-]*)', alternative)
        if not found:
            return None
        lowest.append(max(found, key=numbers))
    return min(lowest, key=numbers, default=None)


def maven_bound(rule: str) -> str | None:
    found = re.match(r'\s*[\[(]?\s*(\d[^,\])\s]*)', rule)
    return found and found[1]


def _jars(folder: Path) -> list[Path]:
    try:
        return sorted(path for path in folder.iterdir() if path.suffix.lower() == '.jar' and path.is_file())
    except FileNotFoundError:
        return []


def _sha512(path: Path) -> str:
    return hashlib.sha512(path.read_bytes()).hexdigest()

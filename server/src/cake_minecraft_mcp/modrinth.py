"""Finds mods and the libraries they need on Modrinth, and keeps the files."""
import hashlib
import json
import re
import threading
import urllib.error
import urllib.parse
from collections.abc import Callable, Sequence
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from importlib.metadata import version as installed_version
from pathlib import Path

from .client import BridgeError
from .files import write_whole

API = 'https://api.modrinth.com/v2/'
FILES = 'https://cdn.modrinth.com/'
# A slug or ID, and after @ a version's number or ID
NAME = re.compile(r"(-?)([\w!$()`.+,\"'][\w!$()`.+,\"'-]{1,63})(?:@([^\s/\\]{1,64}))?")
FILE_NAME = re.compile(r'[^<>:"/\\|?*\x00-\x1f]+\.jar')
KINDS = ('release', 'beta', 'alpha')
LARGEST = 512 << 20
TRIES = 3
ROUNDS = 5  # a library in another version may need other libraries


@dataclass(frozen=True)
class ModFile:
    mod: str
    version: str
    name: str
    url: str
    sha512: str
    needed_by: str | None = None  # None: somebody asked for it


@dataclass
class Found:
    files: list[ModFile] = field(default_factory=list)
    missing: list[dict] = field(default_factory=list)  # libraries that Modrinth can't give


def read_url(url: str, cancel: threading.Event) -> bytes:
    """Raises FileNotFoundError for what isn't there, and OSError for every other problem."""
    from urllib import request as web  # only when it's needed: it asks the system for its proxy settings
    request = web.Request(url, headers={'User-Agent': f'cake-minecraft-mcp/{installed_version("cake-minecraft-mcp")}'})
    for left in reversed(range(TRIES)):
        try:
            with web.urlopen(request, timeout=30) as answer:
                parts, size = [], 0
                while part := answer.read(1 << 20):
                    if cancel.is_set():
                        raise BridgeError('START_CANCELLED', 'The start was cancelled during a download.')
                    parts.append(part)
                    if (size := size + len(part)) > LARGEST:
                        raise OSError(f'larger than {LARGEST >> 20} MB')
                return b''.join(parts)
        except urllib.error.HTTPError as e:
            if e.code == 404:
                raise FileNotFoundError(url) from None
            if not left or e.code < 500 and e.code != 429:
                raise
        except OSError:
            if not left:
                raise
        if cancel.wait(1):
            raise BridgeError('START_CANCELLED', 'The start was cancelled during a download.')
    raise AssertionError


class Modrinth:
    def __init__(self, kept: Path, read: Callable[[str, threading.Event], bytes] | None = None):
        self._kept = kept  # files, by hash
        self.read = read or read_url

    def find(self, names: Sequence[str], mc_version: str, loader: str, cancel: threading.Event) -> Found:
        """`names` get their newest build, or the one after @. A library gets the version a mod asks for, or its newest.
        A name after - is a library to leave out, for example because the project itself has it."""
        return _Search(self._json, mc_version, loader, cancel).run(names)

    def fetch(self, files: Sequence[ModFile], cancel: threading.Event) -> list[Path]:
        with ThreadPoolExecutor(4) as pool:
            return list(pool.map(lambda file: self._fetch(file, cancel), files))

    def _fetch(self, file: ModFile, cancel: threading.Event) -> Path:
        path = self._kept / f'{file.sha512[:32]}.jar'  # all of it can make a path too long for Windows
        try:
            if hashlib.sha512(path.read_bytes()).hexdigest() == file.sha512:
                return path
        except OSError:
            pass  # not there yet
        try:
            data = self.read(file.url, cancel)
        except OSError as e:
            raise _not_reached(file.name, e) from None
        if hashlib.sha512(data).hexdigest() != file.sha512:
            raise BridgeError('MOD_DAMAGED', f'{file.name} is not the file that Modrinth describes. Nothing was started. Try again later.')
        try:
            self._kept.mkdir(parents=True, exist_ok=True)
            write_whole(path, data)
        except OSError as e:
            raise BridgeError('MOD_NOT_SAVED', f'{file.name} could not be saved in {self._kept}: {str(e)[:200]}') from None
        return path

    def _json(self, path: str, cancel: threading.Event):
        """None for what isn't there."""
        try:
            return json.loads(self.read(API + path, cancel))
        except FileNotFoundError:
            return None
        except (OSError, ValueError) as e:
            raise _not_reached('Modrinth', e) from None


def _not_reached(what: str, e: Exception) -> BridgeError:
    return BridgeError('MODRINTH_NOT_REACHED', f'{what} could not be read ({type(e).__name__}: {str(e)[:200]}). Mods need the internet. '
                                               f'Try again, or start without `mods`.')


class _Search:
    def __init__(self, ask: Callable, mc_version: str, loader: str, cancel: threading.Event):
        self._ask, self._mc_version, self._loader, self._cancel = ask, mc_version, loader, cancel
        self._known: dict[str, object] = {}

    def run(self, names: Sequence[str]) -> Found:
        named: dict[str, dict] = {}  # project ID -> version
        left_out = set()
        for name in names:
            if not (parts := NAME.fullmatch(name)) or parts[1] and parts[3]:
                raise BridgeError('BAD_MOD_NAME', f'{name[:100]} is no mod name. Use the last part of its address on Modrinth, such as '
                                                  f'"jei", "jei@<version>", or "-jei" to leave a library out.')
            if parts[1]:
                left_out.add(self._project(parts[2])['id'])
            else:
                version = self._named(parts[2], parts[3])
                named[version['project_id']] = version
        pins: dict[str, dict] = {}
        for _ in range(ROUNDS):
            chosen, missing, asked = self._walk(named, left_out, pins)
            if asked.keys() == pins.keys() and all(asked[key]['id'] == pins[key]['id'] for key in pins):
                break
            pins = asked
        slugs = {project: self._project(project)['slug'] for project in chosen}
        return Found([self._file(version, slugs[project], slugs.get(by)) for project, (version, by) in chosen.items()],
                     [entry | {'needed_by': slugs[entry['needed_by']]} for entry in missing])

    def _walk(self, named: dict, left_out: set, pins: dict) -> tuple[dict, list[dict], dict]:
        """From the named mods to everything they need."""
        chosen = {project: (version, None) for project, version in named.items()}
        missing, asked = [], {}
        waiting = list(named)
        while waiting:
            by = waiting.pop(0)
            for need in chosen[by][0]['dependencies']:
                if need['dependency_type'] != 'required':
                    continue
                pinned = self._get(f'version/{need["version_id"]}') if need.get('version_id') else None
                project = need.get('project_id') or pinned and pinned['project_id']
                if not project:  # a file from somewhere else
                    missing.append({'mod': need.get('file_name') or 'a mod without a name', 'needed_by': by, 'why': 'It is not on Modrinth.'})
                    continue
                if project in left_out or project in named:
                    continue
                if pinned and self._fits(pinned) and (project not in asked or pinned['date_published'] > asked[project]['date_published']):
                    asked[project] = pinned
                if project in chosen:
                    continue
                if version := pins.get(project) or self._newest(project):
                    chosen[project] = version, by
                    waiting.append(project)
                elif not any(entry.get('project') == project for entry in missing):
                    missing.append({'mod': (self._get(f'project/{project}') or {}).get('slug', project), 'needed_by': by, 'project': project,
                                    'why': f'It has no build for Minecraft {self._mc_version} on {self._loader}.'})
        return chosen, [{key: value for key, value in entry.items() if key != 'project'} for entry in missing], asked

    def _get(self, path: str):
        if self._cancel.is_set():
            raise BridgeError('START_CANCELLED', 'The start was cancelled while mods were looked up.')
        if path not in self._known:
            self._known[path] = self._ask(path, self._cancel)
        return self._known[path]

    def _project(self, name: str) -> dict:
        if project := self._get(f'project/{urllib.parse.quote(name, safe="")}'):
            return project
        raise BridgeError('MOD_NOT_FOUND', f'Modrinth has no mod {name}. Use the last part of its address there. A mod that is only on '
                                           f'CurseForge has to be put into the `mods` folder of the run folder by the author.')

    def _builds(self, project: str) -> list[dict]:
        """Newest first."""
        query = urllib.parse.urlencode({'loaders': json.dumps([self._loader]), 'game_versions': json.dumps([self._mc_version]),
                                        'include_changelog': 'false'})
        found = self._get(f'project/{urllib.parse.quote(project, safe="")}/version?{query}') or []
        return sorted((v for v in found if v['files']), key=lambda v: v['date_published'], reverse=True)

    def _newest(self, project: str) -> dict | None:
        builds = self._builds(project)
        return next((v for kind in KINDS for v in builds if v['version_type'] == kind), None)

    def _named(self, name: str, number: str | None) -> dict:
        project = self._project(name)
        if not number:
            if version := self._newest(project['id']):
                return version
            raise BridgeError('MOD_NOT_FOUND', f'{name} has no build for Minecraft {self._mc_version} on {self._loader} on Modrinth.')
        builds = self._builds(project['id'])
        if version := next((v for v in builds if number in (v['id'], v['version_number'])), None):
            return version
        some = ', '.join(v['version_number'] for v in builds[:5]) or 'none'
        raise BridgeError('MOD_NOT_FOUND', f'{name} has no version {number} for Minecraft {self._mc_version} on {self._loader}. Newest: {some}.')

    def _fits(self, version: dict) -> bool:
        return bool(version['files']) and self._loader in version['loaders'] and self._mc_version in version['game_versions']

    @staticmethod
    def _file(version: dict, slug: str, by: str | None) -> ModFile:
        file = next((f for f in version['files'] if f.get('primary')), version['files'][0])
        if not FILE_NAME.fullmatch(file['filename']) or not file['url'].startswith(FILES) \
                or not re.fullmatch('[0-9a-f]{128}', file['hashes']['sha512']):
            raise BridgeError('MOD_REFUSED', f'{slug} {version["version_number"]} is no jar file that can be used here.')
        return ModFile(slug, version['version_number'], file['filename'], file['url'], file['hashes']['sha512'], by)

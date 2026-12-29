"""Compares the agent's names files with every Minecraft release from 1.12, without starting the game.

    python tools/names_check.py                 a table: which names file fits which release, and what is missing
    python tools/names_check.py 1.21.5 26.1     only these releases, with the reason for each missing name

It downloads the game and its names from Mojang, MCP names from Forge's Maven for 1.12, and Yarn's from Fabric's. Only a list of the names is
kept, in ~/.cake-minecraft-mcp/names-check. Never commit it: Mojang's names may be used, but not passed on.

A name that fits only means that it exists. Whether it does the same is checked in the running game.
"""
from __future__ import annotations

import csv
import gzip
import io
import json
import re
import struct
import sys
import urllib.request
import zipfile
from pathlib import Path
from typing import NamedTuple

MANIFEST = 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json'
FORGE = 'https://maven.minecraftforge.net/de/oceanlabs/mcp/'
YARN = 'https://maven.fabricmc.net/net/fabricmc/yarn/'
YARN_BUILDS = 'https://meta.fabricmc.net/v2/versions/yarn/'
CACHE = Path.home() / '.cake-minecraft-mcp' / 'names-check'
NAMES = Path(__file__).resolve().parent.parent / 'agent/src/main/resources/names'
RELEASES = NAMES.parent / 'releases.properties'  # release without a file of its own -> the one the agent uses there

PRIMITIVES = {'B': 'byte', 'C': 'char', 'D': 'double', 'F': 'float', 'I': 'int', 'J': 'long', 'S': 'short', 'Z': 'boolean', 'V': 'void'}

# What the agent does with each key. A new key must be added here too; a test checks that.
CLASSES = {'client.class', 'client.gui_class', 'screenshot.class', 'key.class', 'player.class', 'hit.class', 'hit.block_class',
           'hit.entity_class', 'pos.class', 'level.class', 'server.class', 'screen.class', 'container.class', 'widget.class', 'textbox.class', 'list.class', 'row.class', 'inventory.class', 'slot.class', 'registry.class'}
CLASS_LISTS = {'client.join_screens', 'client.world_screens', 'client.world_questions', 'client.loading_screens', 'client.server_screens'}
# Screens the bridge must not touch: servers, Realms, friends, and what can change the author's worlds. The agent only knows
# those in its lists, so a new one of the game has to be noticed here.
SENSITIVE = re.compile(r'com\.mojang\.realmsclient\..*Screen|net\.minecraft\.client\.gui\.(?:screens\.(?:(?:multiplayer|friends)\.\w+Screen'
                       r'|\w*(?:Join|Edit|Manage)Server\w*Screen|dialog\.DialogScreen|worldselection\.(?:Select|Create|Edit|Optimize)World\w*Screen'
                       r'|ConfirmScreen|\w*(?:BackupConfirm|DatapackLoadFailure|RecoverWorldData|FileFixerAborted)\w*Screen)'
                       r'|Gui(?:Multiplayer|ScreenServerList|ScreenAddServer|ScreenRealmsProxy|WorldSelection|CreateWorld|WorldEdit|YesNo))')
WORDS = {'screenshot.args', 'connection.command_prefix', 'connection.command_args', 'client.open_world_args'}
# Methods with arguments. '@key' is the type at the end of that key's path, or the class in it.
CALLS = {'client.run': ['java.lang.Runnable'], 'client.set_screen': ['@screen.class'], 'client.pick': ['float'],
         'player.set_yaw': ['float'], 'player.set_pitch': ['float'], 'level.block': ['@pos.class'], 'level.block_entity': ['@pos.class'],
         'server.run': ['java.lang.Runnable'], 'server.level': ['@level.dimension'], 'server.player': ['@entity.uuid'],
         'registry.key': ['@slot.item'], 'screen.key': ['char', 'int'], 'list.entry': ['int'], 'list.row_top': ['int'], 'list.row_bottom': ['int']}
# Calls whose arguments differ between versions: the words for them are in the names file, or these.
WORD_CALLS = {'client.open_world': ('client.open_world_args', 'name'), 'connection.command': ('connection.command_args', 'line')}
WORD_TYPES = {'name': 'java.lang.String', 'line': 'java.lang.String', 'null': 'null', 'screen': '@client.screen'}
PATHS = set('''client.instance client.screen client.overlay client.level client.stop client.singleplayer client.tick client.gui_width client.gui_height
    registry.items client.world_folder client.connection client.keys client.player client.server client.hit screenshot.target
    key.name key.clicks key.down player.x player.eye_y player.z player.yaw player.pitch entity.type entity.name entity.uuid
    hit.type hit.block hit.side hit.entity pos.x pos.y pos.z level.dimension screen.title screen.closes_on_esc screen.close
    container.children container.focused widget.text widget.x widget.y widget.width widget.height widget.active widget.visible
    textbox.value textbox.x textbox.y textbox.width textbox.height textbox.active textbox.visible textbox.focused player.y player.eye_height
    list.row_left list.row_width list.row_height list.size list.left list.top list.right list.bottom list.scroll list.header row.text
    inventory.left inventory.top inventory.slots
    slot.x slot.y slot.active slot.empty slot.item slot.name slot.count'''.split())
# Where a path starts, if not at the class of its own group.
STARTS = {'connection.command': '@client.connection', 'screenshot.target': '@client.class', 'hit.block': '@hit.block_class', 'hit.side': '@hit.block_class',
          'hit.entity': '@hit.entity_class', 'entity.type': '@player.class', 'entity.name': '@player.class', 'entity.uuid': '@player.class'}
ADDED_BY_FORGE = {('net.minecraft.item.Item', 'getRegistryName()'): 'net.minecraft.util.ResourceLocation'}
ARGUMENTS = {'folder': 'java.io.File', 'name': 'java.lang.String', 'width': 'int', 'height': 'int', 'one': 'int', 'callback': 'java.util.function.Consumer',
             'target': '@screenshot.target'}


class Class(NamedTuple):
    parent: str
    interfaces: tuple[str, ...]
    fields: dict[str, str]  # name -> type
    methods: list[tuple[str, tuple[str, ...], str]]  # name, parameters, result


# ---- What a release contains ----

def read_class(data: bytes) -> tuple[str, str, list[str], list[tuple[str, str]], list[tuple[str, str]]]:
    """Name, parent, interfaces, fields and methods, as they are in the file."""
    pool: dict[int, object] = {}
    at, index = 10, 1
    count = struct.unpack_from('>H', data, 8)[0]
    while index < count:
        tag = data[at]
        if tag == 1:
            size = struct.unpack_from('>H', data, at + 1)[0]
            pool[index] = data[at + 3:at + 3 + size].decode('utf-8', 'replace')
            at += 3 + size
        else:
            if tag == 7:
                pool[index] = struct.unpack_from('>H', data, at + 1)[0]
            at += {7: 3, 8: 3, 16: 3, 19: 3, 20: 3, 15: 4, 5: 9, 6: 9}.get(tag, 5)
        index += 2 if tag in (5, 6) else 1  # long and double take two places

    def number() -> int:
        nonlocal at
        at += 2
        return struct.unpack_from('>H', data, at - 2)[0]

    def class_name() -> str:
        return pool.get(pool.get(number()), 'java/lang/Object')

    def members() -> list[tuple[str, str]]:
        nonlocal at
        found = []
        for _ in range(number()):
            number()
            found.append((pool[number()], pool[number()]))
            for _ in range(number()):
                at += 6 + struct.unpack_from('>I', data, at + 2)[0]
        return found

    at += 2
    return class_name(), class_name(), [class_name() for _ in range(number())], members(), members()


def types(descriptor: str) -> list[str]:
    """The types in a descriptor, with slashes in class names."""
    return [(PRIMITIVES[kind[0]] if kind[0] != 'L' else kind[1:-1]) + '[]' * len(arrays) for arrays, kind in re.findall(r'(\[*)(L[^;]+;|[BCDFIJSZV])', descriptor)]


def classes_in(jar: bytes):
    with zipfile.ZipFile(io.BytesIO(jar)) as z:
        for name in z.namelist():
            if name.endswith('.class') and not name.startswith('META-INF/') and not name.endswith('-info.class'):
                yield read_class(z.read(name))


def from_jar(jar: bytes, class_names: dict[str, str] | None = None, member_names: dict[tuple[str, ...], str] | None = None) -> dict[str, Class]:
    """With names: obfuscated class -> name, and class, member and a method's descriptor -> name."""
    class_names, member_names = class_names or {}, member_names or {}

    def plain(name: str) -> str:
        kind = name.rstrip('[]')
        return class_names.get(kind, kind).replace('/', '.') + name[len(kind):]

    game = {}
    for name, parent, interfaces, fields, methods in classes_in(jar):
        all_methods = []
        for m, descriptor in methods:
            *takes, gives = types(descriptor)
            all_methods.append((member_names.get((name, m, descriptor), m), tuple(plain(t) for t in takes), plain(gives)))
        game[plain(name)] = Class(plain(parent), tuple(plain(i) for i in interfaces), {member_names.get((name, f), f): plain(types(d)[0]) for f, d in fields}, all_methods)
    return game


def from_mojang(jar: bytes, mappings: str) -> dict[str, Class]:
    class_names, found = {}, {}
    for line in mappings.splitlines():
        if line.startswith('#') or not line.strip():
            continue
        left, short = line.strip().rsplit(' -> ', 1)
        if not line.startswith(' '):
            class_names[short.rstrip(':').replace('.', '/')] = left
            fields, methods = found[left] = {}, []
            continue
        kind, name = left.split(':')[-1].split(' ')
        if '(' in name:
            name, takes = name.rstrip(')').split('(')
            methods.append((name, tuple(takes.split(',')) if takes else (), kind))
        else:
            fields[name] = kind
    game = {}
    for name, parent, interfaces, _, _ in classes_in(jar):  # the mappings don't tell the parents
        def plain(short: str) -> str:
            return class_names.get(short, short.replace('/', '.'))
        if plain(name) in found:
            game[plain(name)] = Class(plain(parent), tuple(plain(i) for i in interfaces), *found[plain(name)])
    return game


def from_mcp(jar: bytes, srg: str, names: dict[str, str]) -> dict[str, Class]:
    class_names, member_names = {}, {}
    for line in srg.splitlines():
        kind, *words = line.split(' ')
        if kind == 'CL:':
            class_names[words[0]] = words[1]
        elif kind == 'FD:' or kind == 'MD:':
            owner, short = words[0].rsplit('/', 1)
            member = words[1 if kind == 'FD:' else 2].rsplit('/', 1)[1]
            member_names[(owner, short) if kind == 'FD:' else (owner, short, words[1])] = names.get(member, member)
    return from_jar(jar, class_names, member_names)


def yarn_names(jar: bytes, tiny: str) -> tuple[dict[str, str], dict[tuple[str, ...], str]]:
    """Obfuscated class -> Yarn's name, and class, member and a method's descriptor -> Yarn's name. Yarn names a method
    only where it first appears, so the classes below it get the name too."""
    class_names, member_names, owner = {}, {}, ''
    for line in tiny.splitlines()[1:]:
        kind, *words = line.strip('\t').split('\t')
        if line.startswith('c\t'):
            owner = words[0]
            class_names[owner] = words[-1]
        elif line.startswith('\tm\t'):
            member_names[owner, words[1], words[0]] = words[-1]
        elif line.startswith('\tf\t'):
            member_names[owner, words[1]] = words[-1]
    classes = {name: ([parent, *interfaces], methods) for name, parent, interfaces, _, methods in classes_in(jar)}

    def above(name: str):
        for one in classes.get(name, ((), ()))[0]:
            yield one
            yield from above(one)
    inherited = {}
    for name, (_, methods) in classes.items():
        for m, descriptor in methods:
            if (name, m, descriptor) not in member_names:
                found = next((member_names[one, m, descriptor] for one in above(name) if (one, m, descriptor) in member_names), None)
                if found:
                    inherited[name, m, descriptor] = found
    return class_names, member_names | inherited


# ---- What the agent would find ----

class Missing(Exception):
    pass


class Checker:
    """Looks names up in the same way as the agent's Names class."""

    def __init__(self, names: dict[str, str], game: dict[str, Class]):
        self.names = names
        self.game = game

    def parents(self, name: str):
        while name in self.game:
            yield name
            name = self.game[name].parent

    def family(self, name: str):
        for one in self.parents(name):
            yield one
            for interface in self.game[one].interfaces:
                yield from self.family(interface)

    def takes(self, wanted: str, given: str) -> bool:
        return given == 'null' and wanted not in PRIMITIVES.values() or wanted == given or wanted == 'java.lang.Object' or wanted in self.family(given)

    def of_type(self, key: str) -> str:
        """'@key' -> the class in that key, or the type at the end of its path. Anything else is a type already."""
        if not key.startswith('@'):
            return key
        key = key[1:]
        if key not in self.names:
            raise Missing(f'needs {key}')
        return self.a_class(self.names[key]) if key in CLASSES else self.end(self.start(key), self.names[key])

    def a_class(self, name: str) -> str:
        if name not in self.game:
            raise Missing(f'there is no {name}')
        return name

    def start(self, key: str) -> str:
        if key in ('client.gui_width', 'client.gui_height') and 'client.gui_class' in self.names:
            return self.of_type('@client.gui_class')
        return self.of_type(STARTS.get(key, '@' + key.split('.')[0] + '.class'))

    def end(self, at: str, path: str) -> str:
        for step in path.split('.'):
            if at not in self.game:
                raise Missing(f"can't look into {at}")
            if step.endswith('()'):
                found = [gives for one in self.family(at) for name, takes, gives in self.game[one].methods if name == step[:-2] and not takes]
            else:
                found = [self.game[one].fields[step] for one in self.parents(at) if step in self.game[one].fields]
            found = found or [gives for (owner, name), gives in ADDED_BY_FORGE.items() if name == step and owner in self.parents(at)]
            if not found:
                raise Missing(f'{at} has no {step}')
            at = found[0]
        return at

    def call(self, at: str, path: str, given: list[str]) -> None:
        *before, name = path.split('.')
        if before:
            at = self.end(at, '.'.join(before))
        for one in self.parents(at):
            if [self.game[one].fields.get(name)] == given:  # the agent sets a field instead
                return
            for method, takes, _ in self.game[one].methods:
                if method == name and len(takes) == len(given) and all(map(self.takes, takes, given)):
                    return
        raise Missing(f'{at} has no {name}({", ".join(given)})')

    def key(self, key: str) -> None:
        value = self.names[key]
        if key in CLASSES:
            self.a_class(value)
        elif key in CLASS_LISTS:
            for one in value.split(','):
                if one.strip().endswith('.') and key == 'client.server_screens':
                    raise Missing(f'{one.strip()} is a whole package, which can have the list of servers in it')
                if not one.strip().endswith('.'):
                    self.a_class(one.strip())
                elif not any(name.startswith(one.strip()) for name in self.game):
                    raise Missing(f'there is no class in {one.strip()}')
        elif key not in WORDS:
            given = self.given(key)
            if given is None:
                self.end(self.start(key), value)
            else:
                self.call(self.start(key), value, given)

    def given(self, key: str) -> list[str] | None:
        """The types of the arguments that the agent calls it with, or None for a path without any."""
        if key in PATHS:
            return None
        if key in CALLS:
            words = CALLS[key]
        elif key in WORD_CALLS:
            words = [WORD_TYPES[a] for a in self.names.get(*WORD_CALLS[key]).split(',')]
        elif key == 'screenshot.method':
            words = [ARGUMENTS[a] for a in self.names['screenshot.args'].split(',')]
        else:
            sys.exit(f"The names check doesn't know {key}. Add it to tools/names_check.py.")
        return [self.of_type(a) for a in words]


def unguarded(names: dict[str, str], game: dict[str, Class], sensitive: list[str] | None = None) -> list[str]:
    """Screens to refuse that no list has. `sensitive`: their names, if they aren't Mojang's or MCP's."""
    listed = [one.strip() for key in CLASS_LISTS if key in names for one in names[key].split(',')]
    return sorted(name for name in (sensitive_of(game) if sensitive is None else sensitive)
                  if not any(name.startswith(one) if one.endswith('.') else name == one for one in listed))


def sensitive_of(game: dict[str, Class]) -> list[str]:
    return [name for name in game if '$' not in name and SENSITIVE.fullmatch(name)]


def check(names: dict[str, str], game: dict[str, Class], sensitive: list[str] | None = None) -> dict[str, str]:
    """Key -> why it doesn't fit. What hangs on a class that is missing isn't listed again."""
    checker, missing = Checker(names, game), {}
    for key in sorted(names, key=lambda k: (k not in CLASSES, list(names).index(k))):
        try:
            checker.key(key)
        except Missing as e:
            first = [k for k in missing if k in CLASSES and str(e) == missing[k]]
            if not first:
                missing[key] = str(e)
    if not {'list.class', 'widget.class'} & set(missing) and {'list.class', 'widget.class'} <= set(names) and 'list.left' not in names:
        if names['widget.class'] not in checker.family(names['list.class']):
            missing['list.left'] = f'{names["list.class"]} is no widget, so its own area is needed'
    if screens := unguarded(names, game, sensitive):
        missing['screens to refuse'] = 'in no list: ' + ', '.join(screens)
    return missing


def read_names(file: Path) -> dict[str, str]:
    text = re.sub(r'\\\r?\n[ \t]*', '', file.read_text(encoding='utf-8'))
    lines = [line.strip() for line in text.splitlines() if line.strip() and not line.strip().startswith('#')]
    return {key.strip(): value.strip() for key, value in (line.split('=', 1) for line in lines)}


# ---- Download ----

def download(url: str) -> bytes:
    with urllib.request.urlopen(urllib.request.Request(url, headers={'User-Agent': 'cake-minecraft-mcp names check'}), timeout=120) as r:
        return r.read()


def versions() -> list[dict]:
    return json.loads(download(MANIFEST))['versions']


def files_of(version: dict) -> dict:
    return json.loads(download(version['url']))['downloads']


def client_jar(version: dict) -> bytes:
    return download(files_of(version)['client']['url'])


def mojang_mappings(version: dict) -> str:
    return download(files_of(version)['client_mappings']['url']).decode()


def yarn_mappings(version: str) -> str:
    """The newest build's file with the obfuscated names, Fabric's intermediary ones and Yarn's."""
    build = json.loads(download(f'{YARN_BUILDS}{version}?limit=1'))[0]['version']
    name = build.replace('+', '%2B')
    with zipfile.ZipFile(io.BytesIO(download(f'{YARN}{name}/yarn-{name}-mergedv2.jar'))) as z:
        return z.read('mappings/mappings.tiny').decode()


def has_yarn(version: str) -> bool:
    """Whether Yarn has names for a release that the bridge can use. Newer ones ship with Mojang's."""
    return (1, 16) <= number(version) <= (1, 21, 11)


def number(version: str) -> tuple[int, ...]:
    return tuple(int(n) for n in version.split('.'))


def releases(versions: list[dict]) -> list[dict]:
    """From 1.12 on, the oldest first."""
    return sorted((v for v in versions if v['type'] == 'release' and number(v['id']) >= (1, 12)), key=lambda v: number(v['id']))


def names_of(version: str) -> str | None:
    """Which names a mod for this version is written with, as far as this check can read them."""
    if number(version) <= (1, 12, 2):
        return 'mcp'
    return 'mojang' if number(version) >= (1, 14, 4) else None


def game_of(version: dict) -> dict[str, Class]:
    file = CACHE / f'{version["id"]}.json.gz'
    if file.exists():
        return {name: Class(c[0], tuple(c[1]), c[2], [(m[0], tuple(m[1]), m[2]) for m in c[3]]) for name, c in json.loads(gzip.decompress(file.read_bytes())).items()}
    print(f'downloading {version["id"]} ...', file=sys.stderr, flush=True)
    files = json.loads(download(version['url']))['downloads']
    jar = download(files['client']['url'])
    if names_of(version['id']) == 'mcp':
        id = version['id']
        with zipfile.ZipFile(io.BytesIO(download(f'{FORGE}mcp/{id}/mcp-{id}-srg.zip'))) as z:
            srg = z.read('joined.srg').decode()
        with zipfile.ZipFile(io.BytesIO(download(f'{FORGE}mcp_stable/39-1.12/mcp_stable-39-1.12.zip'))) as z:
            names = {row['searge']: row['name'] for part in ('fields.csv', 'methods.csv') for row in csv.DictReader(io.StringIO(z.read(part).decode()))}
        game = from_mcp(jar, srg, names)
    elif 'client_mappings' in files:
        game = from_mojang(jar, download(files['client_mappings']['url']).decode())
    else:
        game = from_jar(jar)  # from 26.1 on
    if 'net.minecraft.client.Minecraft' not in game:
        sys.exit(f'{version["id"]}: no plain names found. Mojang may have changed how it publishes them.')
    CACHE.mkdir(parents=True, exist_ok=True)
    part = file.with_suffix('.part')
    part.write_bytes(gzip.compress(json.dumps(game).encode()))
    part.replace(file)
    return game


def yarn_game_of(version: dict) -> tuple[dict[str, Class], list[str]]:
    """The game with Yarn's names, and those of the screens to refuse, which are known by Mojang's names."""
    file = CACHE / f'{version["id"]}-yarn2.json.gz'  # the 2 is for what is in it
    if not file.exists():
        print(f'downloading {version["id"]} with Yarn\'s names ...', file=sys.stderr, flush=True)
        jar = client_jar(version)
        classes, members = yarn_names(jar, yarn_mappings(version['id']))
        shorts = {left: short.rstrip(':') for left, short in (line.split(' -> ') for line in mojang_mappings(version).splitlines() if line.endswith(':') and ' -> ' in line)}
        called = {left: classes.get(short.replace('.', '/'), short).replace('/', '.') for left, short in shorts.items() if '$' not in left}
        CACHE.mkdir(parents=True, exist_ok=True)
        part = file.with_suffix('.part')
        part.write_bytes(gzip.compress(json.dumps([from_jar(jar, classes, members), called]).encode()))
        part.replace(file)
    game, called = json.loads(gzip.decompress(file.read_bytes()))
    sensitive = [yarn for mojang, yarn in called.items() if SENSITIVE.fullmatch(mojang)]  # not kept, because SENSITIVE grows
    return {name: Class(c[0], tuple(c[1]), c[2], [(m[0], tuple(m[1]), m[2]) for m in c[3]]) for name, c in game.items()}, sensitive


def check_yarn(versions: list[dict], files: dict[str, dict[str, str]], listed: dict[str, str]) -> int:
    """The same for projects with Yarn's names: a file of its own, or the one that releases.properties names."""
    broken = 0
    for version in versions:
        id = version['id']
        of = id if id in files else listed.get(id, id)
        if of not in files:
            print(f'{id:9} yarn: no names file')
            broken += 1
            continue
        missing = check(files[of], *yarn_game_of(version))
        broken += bool(missing)
        print(f'{id:9} yarn: {"own file" if of == id else "file of " + of:15} {len(files[of]) - len(missing):3} of {len(files[of]):3} fit')
        for key, why in missing.items():
            print(f'            {key}: {why}')
    return broken


def wrong_in_list(release: str, fits: list[str], listed: dict[str, str]) -> str | None:
    """What releases.properties has to change for this release. `fits`: the files that fit it fully, the best one first."""
    if release in fits:
        return None
    if release in listed:
        return None if listed[release] in fits else f"releases.properties says {listed[release]}, which doesn't fit"
    return f'fits the file of {fits[0]}, but releases.properties has no line for it' if fits else None


def main(wanted: list[str]) -> int:
    files = {tuple(f.stem.split('-', 1)): read_names(f) for f in NAMES.glob('*.properties')}
    every = releases(versions())
    unknown = set(wanted) - {v['id'] for v in every}
    if unknown:
        sys.exit(f'no such release from 1.12 on: {", ".join(sorted(unknown))}')
    broken, listed = 0, read_names(RELEASES)
    every = [v for v in every if not wanted or v['id'] in wanted]
    for version in every:
        id = version['id']
        if not names_of(id):
            print(f'{id:9} not checked: no Mojang names exist, and there is no names file with others')
            continue
        game = game_of(version)
        fitting = sorted(((len(check(names, game)), id != of, -len(names), of) for (of, kind), names in files.items() if kind == names_of(id)))
        if wrong := wrong_in_list(id, [of for count, _, _, of in fitting if not count], listed):
            print(f'{id:9} {wrong}')
            broken += 1
        for count, other, size, of in fitting if wanted else [f for f in fitting if not f[1]] or fitting[:1]:
            missing = check(files[of, names_of(id)], game)
            broken += bool(missing) and not other
            print(f'{id:9} {"file of " + of if other else "own file":15} {-size - count:3} of {-size:3} fit' + (f', missing: {", ".join(missing)}' if missing and not wanted else ''))
            if wanted:
                for key, why in missing.items():
                    print(f'            {key}: {why}')
    broken += check_yarn([v for v in every if has_yarn(v['id'])], {of: names for (of, kind), names in files.items() if kind == 'yarn'}, listed)
    return 1 if broken else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))

"""Writes the agent's names files for projects with Yarn's names, from those with Mojang's names.

    python tools/yarn_names.py                  a file for each release that has one with Mojang's names, or that no other fits
    python tools/yarn_names.py 1.20.4           only this release

Both sets name the same members of the obfuscated game, so each step of a path is looked up there. The names check then
reads the result like any other names file. Yarn is in the public domain (CC0), so its names may be passed on. It ends
with 1.21.11: newer releases ship with Mojang's names.
"""
from __future__ import annotations

import re
import sys
from typing import NamedTuple

import names_check as nc

WHOLE = re.compile(r'net\.minecraft\.client\.(?:realms|gui\.screen\.multiplayer)\.|com\.mojang\.realmsclient\.')
LETTERS = {name: letter for letter, name in nc.PRIMITIVES.items()}


class Both(NamedTuple):
    """One release with both sets of names."""
    game: dict[str, nc.Class]  # with Mojang's names
    classes: dict[str, str]  # Mojang's name -> obfuscated, with slashes
    members: dict[tuple, str]  # Mojang's class and field, or class, method and what it takes -> obfuscated
    yarn_classes: dict[str, str]  # obfuscated -> Yarn's name, with slashes
    yarn_members: dict[tuple, str]  # as names_check.from_jar takes them


def obfuscated(mappings: str) -> tuple[dict[str, str], dict[tuple, str]]:
    """Mojang's mappings, read from Mojang's side."""
    classes, members, owner = {}, {}, ''
    for line in mappings.splitlines():
        if line.startswith('#') or not line.strip():
            continue
        left, short = line.strip().rsplit(' -> ', 1)
        if not line.startswith(' '):
            owner = left
            classes[left] = short.rstrip(':').replace('.', '/')
            continue
        name = left.split(':')[-1].split(' ')[1]
        if '(' in name:
            name, takes = name.rstrip(')').split('(')
            members[owner, name, tuple(takes.split(',')) if takes else ()] = short
        else:
            members[owner, name] = short
    return classes, members


class Translator(nc.Checker):
    def __init__(self, names: dict[str, str], both: Both):
        super().__init__(names, both.game)
        self.both = both

    def class_name(self, name: str) -> str:
        short = self.both.classes.get(name)
        return name if short is None else self.both.yarn_classes.get(short, short).replace('/', '.')

    def descriptor(self, kind: str) -> str:
        plain = kind.rstrip('[]')
        inner = LETTERS.get(plain) or 'L' + self.both.classes.get(plain, plain.replace('.', '/')) + ';'
        return '[' * ((len(kind) - len(plain)) // 2) + inner

    def member(self, owner: str, name: str, takes: tuple[str, ...] | None = None, gives: str = '') -> str:
        """Yarn's name of a member that this class itself has."""
        key = (owner, name) if takes is None else (owner, name, takes)
        if key not in self.both.members:
            return name  # of Java, or of a library
        short, of = self.both.members[key], self.both.classes[owner]
        there = (of, short) if takes is None else (of, short, '(' + ''.join(map(self.descriptor, takes)) + ')' + self.descriptor(gives))
        found = self.both.yarn_members.get(there)
        if found is None and short != name:
            raise nc.Missing(f'Yarn has no name for {owner}.{name}')
        return found or name

    def path(self, at: str, path: str) -> str:
        """The same path with Yarn's names. Each step is found as the names check finds it."""
        steps = []
        for step in path.split('.'):
            if step.endswith('()'):
                owner, gives = next((one, gives) for one in self.family(at) for name, takes, gives in self.game[one].methods if name == step[:-2] and not takes)
                steps.append(self.member(owner, step[:-2], (), gives) + '()')
            else:
                owner = next(one for one in self.parents(at) if step in self.game[one].fields)
                gives = self.game[owner].fields[step]
                steps.append(self.member(owner, step))
            at = gives
        return '.'.join(steps)

    def called(self, at: str, path: str, given: list[str]) -> str:
        *before, name = path.split('.')
        first = ''
        if before:
            first, at = self.path(at, '.'.join(before)) + '.', self.end(at, '.'.join(before))
        for one in self.parents(at):
            if [self.game[one].fields.get(name)] == given:
                return first + self.member(one, name)
            for method, takes, gives in self.game[one].methods:
                if method == name and len(takes) == len(given) and all(map(self.takes, takes, given)):
                    return first + self.member(one, name, takes, gives)
        raise nc.Missing(f'{at} has no {name}')

    def screens(self, value: str, whole: bool) -> str:
        """The screens of the list by their own names, because Yarn sorts them into other packages. `whole`: of Realms and
        servers it is the package, so a screen there is refused whatever another build of Yarn calls it."""
        found = set()
        for one in value.split(','):
            one = one.strip()
            found |= {name for name in self.game if name.startswith(one) and 'net.minecraft.client.gui.screens.Screen' in self.parents(name)} if one.endswith('.') else {one}
        yarn = {self.class_name(name) for name in found}
        if whole:
            yarn = {WHOLE.match(name)[0] if WHOLE.match(name) else name for name in yarn}
        return ',\\\n\t'.join([''] + sorted(yarn))[1:]

    def value(self, key: str) -> str:
        value = self.names[key]
        if key in nc.CLASSES:
            return self.class_name(value)
        if key in nc.CLASS_LISTS:
            return self.screens(value, whole=key == 'client.join_screens')
        if key in nc.WORDS:
            return value
        given = self.given(key)
        return self.path(self.start(key), value) if given is None else self.called(self.start(key), value, given)


def both_of(version: dict) -> Both:
    jar, mappings, tiny = nc.client_jar(version), nc.mojang_mappings(version), nc.yarn_mappings(version['id'])
    return Both(nc.from_mojang(jar, mappings), *obfuscated(mappings), *nc.yarn_names(jar, tiny))


def main(wanted: list[str]) -> int:
    versions = {v['id']: v for v in nc.releases(nc.versions())}
    own = [f.stem.split('-')[0] for f in nc.NAMES.glob('*-mojang.properties')]
    listed = nc.read_names(nc.RELEASES)
    for id in wanted or sorted(filter(nc.has_yarn, versions), key=lambda v: (v not in own, nc.number(v))):  # the shared ones first
        of = id if id in own else listed[id]
        shared = nc.NAMES / f'{of}-yarn.properties'
        if not wanted and id != of and not nc.check(nc.read_names(shared), *nc.yarn_game_of(versions[id])):
            continue
        source = f'{of}-mojang.properties'
        names = nc.read_names(nc.NAMES / source)
        translator = Translator(names, both_of(versions[id]))
        lines = [f"# Minecraft {id} with Yarn's names. Written by tools/yarn_names.py from {source}, which explains the keys."]
        for key in names:
            lines.append(f'{key}={translator.value(key)}')
        (nc.NAMES / f'{id}-yarn.properties').write_text('\n'.join(lines) + '\n', encoding='utf-8', newline='\n')
        print(f'{id}: {len(names)} names', flush=True)
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))

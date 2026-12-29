"""Many games at once: up to twelve small dev clients in a grid, each with a test of its own, all at the same time.

    server/.venv/Scripts/python.exe tools/many_games.py <profile>@<heap> [<profile>@<heap> ...] [--rounds 2,4,8,12]

For example fabric-1.20.4@768M forge-1.12.2@320M. The games are copies (`copy` of mc_start) of the profiles, taken in turn;
a profile may be named more than once. Each needs a template world, a recorded start (one normal start that mc_stop ended)
and `allowed_jvm_args = ["-Xm", "-XX:"]`. Windows only. When too little memory is left, no more games are started and the test goes on with those that run.
"""
from __future__ import annotations

import argparse
import ctypes
import json
import sys
import threading
import time
from ctypes import wintypes
from pathlib import Path

import anyio
from full_session import Session, shades
from mcp import Client
from mcp.client.stdio import StdioServerParameters

from cake_minecraft_mcp.direct import copy_run_folder, in_copy
from cake_minecraft_mcp.mcp_server import HOME
from cake_minecraft_mcp.profile import load_by_name
from cake_minecraft_mcp.system import free_memory

Y = 100
SPOT = [0, Y, 3]
WIDTH, HEIGHT = 480, 270
SMALL = {'overrideWidth': WIDTH, 'overrideHeight': HEIGHT, 'guiScale': 1, 'renderDistance': 4, 'simulationDistance': 5, 'maxFps': 30,
         'enableVsync': 'false', 'soundCategory_master': 0.0, 'mipmapLevels': 0}
COLOURS = ('white', 'orange', 'magenta', 'light_blue', 'yellow', 'lime', 'pink', 'gray', 'cyan', 'purple', 'blue', 'red')
GB = 1 << 30
# Little memory: one garbage collector thread, less compiled code, and a heap that shrinks again
JVM = ['-Xms64M', '-XX:+UseSerialGC', '-XX:TieredStopAtLevel=1', '-XX:MinHeapFreeRatio=10', '-XX:MaxHeapFreeRatio=25']
# What the tests ask for, in the words of 1.12
OLD = {'oak_log': 'log', 'oak_planks': 'planks', 'raw_iron': 'iron_ore', 'lever[face=floor]': 'lever 5', 'oak_door[half=lower]': 'wooden_door 0',
       'oak_door[half=upper]': 'wooden_door 8', 'redstone_lamp[lit=false]': 'redstone_lamp', 'redstone_lamp[lit=true]': 'lit_redstone_lamp',
       'oak_door[open=false]': 'wooden_door 0', 'oak_door[open=true]': 'wooden_door 4', 'pig_spawn_egg': 'spawn_egg 1 0 {EntityTag:{id:"minecraft:pig"}}'}


class One(Session):
    """One of the games. `number` counts from 1."""

    def __init__(self, client: Client, number: int, game: str, started: dict):
        super().__init__(client)
        self.number, self.game, self.old = number, game, started['minecraft'].startswith('1.12')
        self.log: list[str] = []
        self.about = f'{started["minecraft"]} {started["loader"]}'

    async def call(self, tool: str, **args) -> dict:
        result = await super().call(tool, game=self.game, **args)
        if result.get('game', self.game) != self.game:
            self.check('the answer comes from the right game', False, result)
        return result

    def check(self, what: str, ok: bool, seen: object = None) -> None:
        self.log.append(('ok   ' if ok else 'FAIL ') + what + ('' if ok else ': ' + json.dumps(seen, ensure_ascii=False)[:500]))
        if not ok:
            self.failed.append(what)

    async def chat(self, command: str) -> str:
        return ' | '.join((await self.call('command', command=command, ticks=3)).get('chat', []))

    def name(self, modern: str) -> str:
        return OLD.get(modern, modern) if self.old else modern

    async def is_block(self, x: int, y: int, z: int, block: str) -> bool:
        """Asks the world itself, not the screen."""
        if self.old:
            return 'Successfully found' in await self.chat(f'testforblock {x} {y} {z} {self.name(block)}')
        return 'it is so' in await self.chat(f'execute if block {x} {y} {z} {block} run say it is so')

    async def becomes(self, x: int, y: int, z: int, block: str, limit_s: float = 60) -> bool:
        end = time.monotonic() + limit_s
        while time.monotonic() < end:
            if await self.is_block(x, y, z, block):
                return True
            await anyio.sleep(0.5)
        return False

    async def pigs(self) -> bool:
        if self.old:
            return 'Found' in await self.chat('testfor @e[type=pig]')
        return 'it is so' in await self.chat('execute if entity @e[type=pig] run say it is so')

    async def has(self, item: str, count: int) -> tuple[bool, str]:
        """Whether the player has that many."""
        if self.old:
            found = await self.chat(f'clear @p {self.name(item)} -1 0')
            return f'has {count} items' in found, found
        found = await self.chat(f'clear @p {item} 0')
        return f'Found {count} ' in found, found

    async def put(self, item: str, slot: int) -> None:
        """From the player's part of the open screen into one of its slots."""
        for one in (await self.slots()).values():
            if one.get('item') == f'minecraft:{self.name(item)}':
                await self.call('click', target=one['id'])
                await self.call('click', target=(await self.slots())[slot]['id'])
                return

    async def slot(self, number: int, item: str, limit_s: float = 60) -> dict:
        end = time.monotonic() + limit_s
        while (found := (await self.slots()).get(number, {})).get('item') != f'minecraft:{self.name(item)}' and time.monotonic() < end:
            await anyio.sleep(0.5)
        return found


async def chest(s: One) -> None:
    await s.commands(f'setblock 0 {Y} 3 chest', f'give @p stone {s.number}')
    await s.call('use', block=SPOT)
    stone = [slot['id'] for slot in (await s.slots()).values() if slot.get('item') == 'minecraft:stone']
    await s.call('click', target=stone[0] if stone else 'none', shift=True)
    found = await s.slot(0, 'stone')
    s.check('a stack goes into the chest', found.get('count') == s.number, found)


async def crafting(s: One) -> None:
    await s.commands(f'setblock 0 {Y} 3 crafting_table', f'give @p {s.name("oak_log")} 1')
    await s.call('use', block=SPOT)
    await s.put('oak_log', 1)
    await s.call('click', target=(await s.slot(0, 'oak_planks'))['id'], shift=True)
    await s.close()
    s.check('a log becomes four planks', *await s.has('oak_planks', 4))


async def furnace(s: One) -> None:
    await s.commands(f'setblock 0 {Y} 3 furnace', f'give @p {s.name("raw_iron")} 1', 'give @p coal 1')
    await s.call('use', block=SPOT)
    await s.put('raw_iron', 0)
    await s.put('coal', 1)
    found = await s.slot(2, 'iron_ingot')
    s.check('the furnace makes an ingot', found.get('count') == 1, found)


async def bow(s: One) -> None:
    await s.commands('gamemode survival', 'give @p bow', 'give @p arrow 5', f'tp @p 0.5 {Y} 0.5 0 -30')
    await s.call('use', hold_ticks=25)
    s.check('the bow shoots one arrow', *await s.has('arrow', 4))


async def lever(s: One) -> None:
    await s.commands(f'setblock 0 {Y} 3 redstone_lamp', f'setblock 0 {Y + 1} 3 {s.name("lever[face=floor]")}')
    dark = await s.is_block(0, Y, 3, 'redstone_lamp[lit=false]')
    await s.call('use', block=[0, Y + 1, 3])
    s.check('the lever lights the lamp', dark and await s.becomes(0, Y, 3, 'redstone_lamp[lit=true]'), dark)


async def door(s: One) -> None:
    await s.commands(f'setblock 0 {Y} 3 {s.name("oak_door[half=lower]")}', f'setblock 0 {Y + 1} 3 {s.name("oak_door[half=upper]")}')
    closed = await s.is_block(0, Y, 3, 'oak_door[open=false]')
    await s.call('use', block=SPOT)
    s.check('the door opens', closed and await s.becomes(0, Y, 3, 'oak_door[open=true]'), closed)


async def anvil(s: One) -> None:
    await s.commands(f'setblock 0 {Y} 3 anvil', 'give @p stick 1')
    await s.call('use', block=SPOT)
    await s.put('stick', 0)
    if s.old:  # newer versions give the text box the focus by themselves
        first = (await s.slots())[0]
        await s.call('click', x=first['x'] + 60, y=first['y'] - 18)
    await s.call('type', key='a', ctrl=True)
    await s.call('type', text=f'Stick of game {s.number}')
    found = await s.slot(2, 'stick')
    s.check('the anvil gives a new name', found.get('name') == f'Stick of game {s.number}', found)


async def walking(s: One) -> None:
    await s.commands(f'setblock 0 {Y - 1} 3 redstone_lamp', f'setblock 0 {Y} 3 stone_pressure_plate', f'fill -1 {Y} 4 1 {Y + 1} 4 stone')
    dark = await s.is_block(0, Y - 1, 3, 'redstone_lamp[lit=false]')
    await s.call('use', key='key.forward', hold_ticks=40)
    s.check('the player walks onto the plate', dark and await s.becomes(0, Y - 1, 3, 'redstone_lamp[lit=true]'), dark)


async def eating(s: One) -> None:
    await s.commands('gamemode survival', 'give @p golden_apple 3')
    await s.call('use', hold_ticks=45)
    s.check('the player eats one apple', *await s.has('golden_apple', 2))


async def options(s: One) -> None:
    async def cape() -> str:
        return ' '.join(one['text'] for one in (await s.call('screen')).get('widgets', []) if one['text'].startswith('Cape'))
    await s.call('type', key='escape')
    await s.call('click', text='Options...')
    await s.call('click', text='Skin Customization...')
    before = await cape()
    await s.call('click', text=before)
    after, end = await cape(), '\u00a7r' if s.old else ''
    s.check('a click changes a setting', {before, after} == {f'Cape{end}: {value}' for value in ('ON', 'OFF')}, [before, after])


async def egg(s: One) -> None:
    await s.commands(f'give @p {s.name("pig_spawn_egg")}')
    none = not await s.pigs()
    await s.call('use', block=[0, Y - 1, 3], side='up')
    await anyio.sleep(1)
    s.check('the egg brings a pig', none and await s.pigs(), none)


async def bucket(s: One) -> None:
    await s.commands('give @p water_bucket')
    await s.call('use', block=[0, Y - 1, 3], side='up')
    s.check('the bucket leaves water', await s.becomes(0, Y, 3, 'water'), None)


TESTS = (chest, crafting, furnace, bow, lever, door, anvil, walking, eating, options, egg, bucket)


async def one_game(s: One, test) -> None:
    """Its own test, with a mark in the chat that must not show up in any other game."""
    try:
        floor = f'concrete {s.number - 1}' if s.old else f'{COLOURS[s.number - 1]}_concrete'
        await s.commands('gamemode creative', f'tp @p 0.5 {Y} 0.5 0 0', f'fill -4 {Y - 1} -4 4 {Y - 1} 6 {floor}',
                         f'fill -4 {Y} -4 4 {Y + 4} 6 air', f'tp @p 0.5 {Y} 0.5 0 0', 'clear @p')
        await s.call('command', command=f'say mark <{s.number}>')
        await test(s)
        await s.close()
        r = await s.call('screenshot')
        s.check('a picture of the world', r.get('width') == WIDTH and shades(r['path']) > 20, r)
    except (KeyError, IndexError, TypeError) as e:
        s.check('the test goes on to its end', False, f'{type(e).__name__}: {e} in line {e.__traceback__.tb_next.tb_lineno}')


async def alone(s: One) -> None:
    lines = (await s.call('read_chat', position=0)).get('chat', [])
    marks = [line for line in lines if 'mark <' in line]
    s.check('only its own mark is in its chat', len(marks) == 1 and f'mark <{s.number}>' in marks[0], marks)


class Counters(ctypes.Structure):
    _fields_ = [('size', wintypes.DWORD), ('faults', wintypes.DWORD)] + [(name, ctypes.c_size_t) for name in (
        'peak_working', 'working', 'a', 'b', 'c', 'd', 'page_file', 'peak_page_file', 'private')]


def windows_of_games() -> dict[int, int]:
    """Process -> window, of every Java program with a window of a game."""
    user32, found = ctypes.WinDLL('user32'), {}
    user32.GetWindowTextW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
    user32.IsWindowVisible.argtypes = [wintypes.HWND]
    user32.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]

    def note(window, _):
        title, owner = ctypes.create_unicode_buffer(200), wintypes.DWORD()
        user32.GetWindowTextW(window, title, 200)
        user32.GetWindowThreadProcessId(window, ctypes.byref(owner))
        if user32.IsWindowVisible(window) and title.value.startswith('Minecraft'):
            found[owner.value] = window
        return True

    user32.EnumWindows(ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)(note), 0)
    return found


def place(window: int, number: int) -> None:
    """Into the grid and to its size, without bringing it to the front. Forge opens its window before it reads options.txt."""
    user32, outer, inner = ctypes.WinDLL('user32'), wintypes.RECT(), wintypes.RECT()
    user32.GetWindowRect.argtypes = user32.GetClientRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
    user32.GetWindowRect(window, ctypes.byref(outer))
    user32.GetClientRect(window, ctypes.byref(inner))
    wide, high = outer.right - outer.left - inner.right + WIDTH, outer.bottom - outer.top - inner.bottom + HEIGHT
    call = user32.SetWindowPos
    call.argtypes = [wintypes.HWND, wintypes.HWND] + [ctypes.c_int] * 4 + [wintypes.UINT]
    column, row = (number - 1) % 4, (number - 1) // 4
    call(window, None, column * WIDTH - 8, row * (HEIGHT + 32), wide, high, 0x0004 | 0x0010 | 0x4000)  # order, focus: unchanged; no waiting


def memory_of(pid: int) -> float:
    """GB that this process has for itself alone."""
    kernel32, counters = ctypes.WinDLL('kernel32'), Counters(size=ctypes.sizeof(Counters))
    kernel32.OpenProcess.restype = wintypes.HANDLE
    kernel32.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
    kernel32.CloseHandle.argtypes = [wintypes.HANDLE]
    kernel32.K32GetProcessMemoryInfo.argtypes = [wintypes.HANDLE, ctypes.POINTER(Counters), wintypes.DWORD]
    handle = kernel32.OpenProcess(0x1000, False, pid)
    if not handle:
        return 0
    kernel32.K32GetProcessMemoryInfo(handle, ctypes.byref(counters), counters.size)
    kernel32.CloseHandle(handle)
    return counters.private / GB


class Watch:
    """Free memory twice a second, and how long mc_status needs while everything else goes on."""

    def __init__(self, client: Client):
        self.client, self.least, self.status, self.bad = client, free_memory(), [], []
        self._end = threading.Event()
        threading.Thread(target=self._memory, daemon=True).start()

    def _memory(self) -> None:
        while not self._end.wait(0.5):
            self.least = min(self.least, free_memory())

    async def run(self) -> None:
        while True:
            begin = time.monotonic()
            games = ((await self.client.call_tool('mc_status', {})).structured_content or {}).get('games', [])
            self.status.append(time.monotonic() - begin)
            self.bad += [(one['game'], one['state']) for one in games if one['state'] in ('not_responding', 'crashed', 'not_running', 'unknown')]
            await anyio.sleep(1)

    def close(self) -> None:
        self._end.set()


def prepare(profile_name: str, copy: int) -> None:
    original = load_by_name(HOME / 'profiles', profile_name)
    run_dir = in_copy(HOME, original, copy).run_dir
    copy_run_folder(original, run_dir, threading.Event())
    path = run_dir / 'options.txt'
    lines = [line for line in path.read_text(encoding='utf-8').splitlines() if line.split(':')[0] not in SMALL] if path.exists() else []
    path.write_text('\n'.join(lines + [f'{key}:{value}' for key, value in SMALL.items()]) + '\n', encoding='utf-8')


async def round_of(client: Client, wanted: int, profiles: list[str]) -> tuple[int, bool]:
    """The number of failed checks, and whether all games could run."""
    free, watch, running, enough = free_memory(), Watch(client), [], True
    print(f'== {wanted} games. Free memory: {free / GB:.1f} GB', flush=True)
    failed = 0
    async with anyio.create_task_group() as background:
        background.start_soon(watch.run)
        try:
            for number in range(1, wanted + 1):
                asked = [profiles[one % len(profiles)].partition('@') for one in range(number)]
                profile, _, heap = asked[-1]
                copy = [one[0] for one in asked].count(profile)
                await anyio.to_thread.run_sync(prepare, profile, copy)
                before = windows_of_games()
                r = (await client.call_tool('mc_start', dict(profile=profile, copy=copy, open_world=True, ignore_input=True,
                                                             jvm_args=[*JVM, f'-Xmx{heap}']))).structured_content or {}
                if 'error' in r:
                    enough = False
                    failed += r['error']['code'] != 'NOT_ENOUGH_MEMORY'
                    print(f'game {number} {profile}: {r["error"]["code"]}: {r["error"]["message"][:300]}', flush=True)
                    break
                s = One(client, number, r['game'], r)
                running.append(s)
                new = {pid: window for pid, window in windows_of_games().items() if pid not in before}
                s.pid = next(iter(new), 0)
                for window in new.values():
                    place(window, number)
                print(f'game {number:2} {s.about:16} ready after {r["seconds"]:5.1f} s, free {free_memory() / GB:.1f} GB', flush=True)
            loaded, begin = free_memory(), time.monotonic()
            async with anyio.create_task_group() as tests:
                for s in running:
                    tests.start_soon(one_game, s, TESTS[s.number - 1])
            took = time.monotonic() - begin
            async with anyio.create_task_group() as marks:
                for s in running:
                    marks.start_soon(alone, s)
            for s in running:
                print(f'game {s.number:2} {s.about:16} {memory_of(s.pid):.1f} GB  ' + '; '.join(s.log), flush=True)
                failed += len(s.failed)
            print(f'{len(running)} tests at once in {took:.0f} s. Free with all games open {loaded / GB:.1f} GB, least {watch.least / GB:.1f} GB')
        finally:
            background.cancel_scope.cancel()
            watch.close()
    stops: dict[int, dict] = {}

    async def stop(s: One) -> None:
        stops[s.number] = (await client.call_tool('mc_stop', {'game': s.game})).structured_content or {}

    async with anyio.create_task_group() as stopping:
        for s in running:
            stopping.start_soon(stop, s)
    for number, r in sorted(stops.items()):
        if r.get('result') != 'closed_by_itself':
            failed += 1
            print(f'FAIL game {number} at its stop: {json.dumps(r)[:500]}', flush=True)
    slow = [seconds for seconds in watch.status if seconds > 2]
    print(f'mc_status: {len(watch.status)} calls, slowest {max(watch.status, default=0):.2f} s, {len(slow)} over 2 s. Bad states: {watch.bad[:5]}')
    failed += len(slow) + len(watch.bad)
    print(f'{len(running)} of {wanted} games, {failed} failed\n', flush=True)
    return failed, enough


async def main(profiles: list[str], rounds: list[int]) -> int:
    failed = 0
    async with Client(StdioServerParameters(command=sys.executable, args=['-m', 'cake_minecraft_mcp', '--max-games', '12'])) as client:
        for wanted in rounds:
            bad, enough = await round_of(client, wanted, profiles)
            failed += bad
            if not enough or bad:
                break
            await anyio.sleep(3)
    return failed


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('profiles', nargs='+', type=lambda text: text if text.partition('@')[2] else parser.error(f'{text}: the heap is missing, such as {text}@768M'))
    parser.add_argument('--rounds', default='2,4,8,12')
    given = parser.parse_args()
    sys.stdout.reconfigure(encoding='utf-8')
    ctypes.WinDLL('user32').SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))  # real pixels, like the games
    sys.exit(min(anyio.run(main, given.profiles, [int(one) for one in given.rounds.split(',')]), 100))

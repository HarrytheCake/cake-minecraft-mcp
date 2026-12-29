"""Many games at once: up to sixteen small dev clients in a grid, each with a test of its own, all at the same time.

    server/.venv/Scripts/python.exe tools/many_games.py <profile>@<heap> [<profile>@<heap> ...] [--rounds 2,4,8,12] [--at-once 4]

For example fabric-1.20.4@768M forge-1.12.2@320M. The games are copies (`copy` of mc_start) of the profiles, taken in turn;
a profile may be named more than once. They use the copies 81 to 96, which keep the settings of small games: tiny window,
short view, no sound. Each profile needs a template world, a recorded start (one normal start that mc_stop ended) and, in
`allowed_jvm_args`, the arguments that the script names if they are missing. Windows only. --first-test 7 begins with the
seventh test. When too little memory is left, no more games are started and the test goes on with those that run; it then ends as
NOT COMPLETE.
"""
from __future__ import annotations

import argparse
import ctypes
import json
import re
import sys
import threading
import time
from collections.abc import Callable
from ctypes import wintypes
from pathlib import Path

import anyio
from full_session import Session, shades
from mcp import Client
from mcp.client.stdio import StdioServerParameters

from cake_minecraft_mcp.client import BridgeError
from cake_minecraft_mcp.direct import DirectStart, copy_run_folder, in_copy
from cake_minecraft_mcp.launcher import check_jvm_args
from cake_minecraft_mcp.mcp_server import HOME
from cake_minecraft_mcp.profile import load_by_name
from cake_minecraft_mcp.system import free_memory, is_same_process

Y = 100
SPOT = [0, Y, 3]
WIDTH, HEIGHT, COLUMNS = 480, 270, 4
MOST = 16
SMALL = {'overrideWidth': WIDTH, 'overrideHeight': HEIGHT, 'guiScale': 1, 'renderDistance': 4, 'simulationDistance': 5, 'maxFps': 30,
         'enableVsync': 'false', 'soundCategory_master': 0.0, 'mipmapLevels': 0}
# In the order of 1.12's numbers
COLOURS = ('white', 'orange', 'magenta', 'light_blue', 'yellow', 'lime', 'pink', 'gray', 'light_gray', 'cyan', 'purple', 'blue', 'brown', 'green', 'red', 'black')
OWN: dict[int, dict] = {}  # options for one game alone, by its number
GB = 1 << 30
FIRST_COPY = 81
BORDERS = 0x00C00000 | 0x00040000 | 0x00080000  # title bar, frame to pull at, system menu
GOOD = ('title', 'menu', 'loading_world', 'in_world')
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
        self.errors, self.pid, self.stopped = 0, 0, False
        self.run_folder = Path(started['run_folder'])
        self.about = f'{started["minecraft"]} {started["loader"]}'

    async def call(self, tool: str, **args) -> dict:
        result = await super().call(tool, game=self.game, **args)
        found = result.get('new_errors') or result.get('error', {}).get('new_errors') or {}
        self.errors += len(found.get('lines', [])) + found.get('more', 0)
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

    async def pigs(self) -> bool | None:
        """Close to the player. None: no answer, which is neither."""
        if self.old:
            found = await self.chat('testfor @e[type=pig,r=8]')
            return True if 'Found' in found else False if 'found nothing' in found else None
        found = await self.chat('execute if entity @e[type=pig,distance=..8]')
        return True if 'Test passed' in found else False if 'Test failed' in found else None

    async def holds(self, block: str, slot: int, item: str) -> bool:
        """Asks the world what is in a slot of the chest or furnace."""
        items = f'Items[{{Slot:{slot}b,id:"minecraft:{item}"}}]'
        if self.old:
            return 'Successfully found' in await self.chat(f'testforblock 0 {Y} 3 {block} -1 {{Items:[{{Slot:{slot}b,id:"minecraft:{item}"}}]}}')
        return 'it is so' in await self.chat(f'execute if data block 0 {Y} 3 {items} run say it is so')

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
    s.check('a stack goes into the chest', found.get('count') == s.number and await s.holds('chest', 0, 'stone'), found)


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
    s.check('the furnace makes an ingot', found.get('count') == 1 and (await s.holds('furnace', 2, 'iron_ingot') or await s.holds('lit_furnace', 2, 'iron_ingot')), found)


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
    before = await s.pigs()
    await s.call('use', block=[0, Y - 1, 3], side='up')
    await anyio.sleep(1)
    s.check('the egg brings a pig', before is False and await s.pigs() is True, before)


async def bucket(s: One) -> None:
    await s.commands('give @p water_bucket')
    await s.call('use', block=[0, Y - 1, 3], side='up')
    s.check('the bucket leaves water', await s.becomes(0, Y, 3, 'water'), None)


TESTS = (chest, crafting, furnace, bow, lever, door, anvil, walking, eating, options, egg, bucket)


async def guarded(s: One, work, *args) -> None:
    """One game's trouble must not hide the results of the others."""
    try:
        await work(s, *args)
    except Exception as e:
        s.check('the test goes on to its end', False, f'{type(e).__name__}: {e}')


async def one_game(s: One, test) -> None:
    """Its own test, with a mark in the chat that must not show up in any other game."""
    floor = f'concrete {s.number - 1}' if s.old else f'{COLOURS[s.number - 1]}_concrete'
    await s.commands('gamemode creative', f'tp @p 0.5 {Y} 0.5 0 0', f'fill -4 {Y - 1} -4 4 {Y - 1} 6 {floor}',
                     f'fill -4 {Y} -4 4 {Y + 4} 6 air', f'tp @p 0.5 {Y} 0.5 0 0', 'clear @p')
    await s.call('command', command=f'say mark <{s.number}>')
    await test(s)
    await s.close()
    r = await s.call('screenshot')
    s.check('a picture from its own folder', (r.get('width'), r.get('height')) == (WIDTH, HEIGHT) and shades(r['path']) > 20
            and Path(r['path']).is_relative_to(s.run_folder), r)


async def alone(s: One) -> None:
    lines, position, more = [], 0, True
    while more:
        r = await s.call('read_chat', position=position)
        lines += r.get('chat', [])
        position, more = r.get('position', 0), r.get('more', False)
    marks = [line for line in lines if 'mark <' in line]
    s.check('only its own mark is in its chat', len(marks) == 1 and f'mark <{s.number}>' in marks[0], marks)


class Counters(ctypes.Structure):
    _fields_ = [('size', wintypes.DWORD), ('faults', wintypes.DWORD)] + [(name, ctypes.c_size_t) for name in (
        'peak_working', 'working', 'a', 'b', 'c', 'd', 'page_file', 'peak_page_file', 'private')]


def process_of(game: str) -> int:
    """From the game's own report, or 0. A title or a new window alone could belong to another program."""
    try:
        info = json.loads((HOME / 'sessions' / game / 'game.json').read_text(encoding='utf-8'))
    except (OSError, ValueError):
        return 0
    return info['pid'] if is_same_process(info['pid'], info['started_ms']) else 0


def windows_of(pid: int) -> list[int]:
    user32, found = ctypes.WinDLL('user32'), []
    user32.IsWindowVisible.argtypes = [wintypes.HWND]
    user32.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]

    def note(window, _):
        owner = wintypes.DWORD()
        user32.GetWindowThreadProcessId(window, ctypes.byref(owner))
        if pid and owner.value == pid and user32.IsWindowVisible(window):
            found.append(window)
        return True

    user32.EnumWindows(ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)(note), 0)
    return found


def place(window: int, number: int) -> None:
    """Into the grid, without title bar and borders, so that sixteen fill a screen of 1920x1080. Doesn't bring it to the front."""
    user32 = ctypes.WinDLL('user32')
    user32.GetWindowLongW.argtypes, user32.SetWindowLongW.argtypes = [wintypes.HWND, ctypes.c_int], [wintypes.HWND, ctypes.c_int, ctypes.c_long]
    style = user32.GetWindowLongW(window, -16)
    if style & BORDERS:
        user32.SetWindowLongW(window, -16, style & ~BORDERS)
    call = user32.SetWindowPos
    call.argtypes = [wintypes.HWND, wintypes.HWND] + [ctypes.c_int] * 4 + [wintypes.UINT]
    call(window, None, *spot(number), WIDTH, HEIGHT, 0x0004 | 0x0010 | 0x0020 | 0x4000)  # order, focus: unchanged; new borders; no waiting


def spot(number: int) -> tuple[int, int]:
    return (number - 1) % COLUMNS * WIDTH, (number - 1) // COLUMNS * HEIGHT


def in_place(window: int, number: int) -> bool:
    user32, outer, inner = ctypes.WinDLL('user32'), wintypes.RECT(), wintypes.RECT()
    user32.GetWindowRect.argtypes = user32.GetClientRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
    user32.GetWindowRect(window, ctypes.byref(outer))
    user32.GetClientRect(window, ctypes.byref(inner))
    return (outer.left, outer.top) == spot(number) and (inner.right, inner.bottom) == (WIDTH, HEIGHT)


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
        self.games: set[str] = set()  # those that are ready
        self._end = threading.Event()
        threading.Thread(target=self._memory, daemon=True).start()

    def _memory(self) -> None:
        while not self._end.wait(0.5):
            self.least = min(self.least, free_memory())

    async def ask(self) -> None:
        begin = time.monotonic()
        try:
            r = (await self.client.call_tool('mc_status', {})).structured_content or {}
        finally:  # also counts a request that is still open at the end
            self.status.append(time.monotonic() - begin)
        self.bad += [(one['game'], one['state']) for one in r.get('games', []) + r.get('ended', [])
                     if one['game'] in self.games and one['state'] not in GOOD]

    async def run(self) -> None:
        while True:
            await self.ask()
            await anyio.sleep(1)

    def close(self) -> None:
        self._end.set()


def prepare(profile_name: str, copy: int, own: dict) -> None:
    original = load_by_name(HOME / 'profiles', profile_name)
    run_dir = in_copy(HOME, original, copy).run_dir
    copy_run_folder(original, run_dir, threading.Event())
    path, wanted = run_dir / 'options.txt', SMALL | own
    lines = path.read_bytes().splitlines() if path.exists() else []  # bytes: 1.12 writes the PC's own encoding
    kept = [line for line in lines if line.split(b':')[0].decode('ascii', 'replace') not in wanted]
    path.write_bytes(b'\n'.join(kept + [f'{key}:{value}'.encode() for key, value in wanted.items()]) + b'\n')


async def start(client: Client, number: int, profiles: list[str], progress: Callable | None = None) -> One | None:
    """None if there isn't enough memory for another game. Any other problem is an error."""
    asked = [profiles[one % len(profiles)].partition('@') for one in range(number)]
    profile, _, heap = asked[-1]
    copy = FIRST_COPY - 1 + [one[0] for one in asked].count(profile)
    await anyio.to_thread.run_sync(prepare, profile, copy, OWN.get(number, {}))
    r = (await client.call_tool('mc_start', dict(profile=profile, copy=copy, open_world=True, ignore_input=True,
                                                 jvm_args=[*JVM, f'-Xmx{heap}']), progress_callback=progress)).structured_content or {}
    if error := r.get('error'):
        print(f'game {number} {profile}: {error["code"]}: {error["message"][:300]}', flush=True)
        if error['code'] == 'NOT_ENOUGH_MEMORY':
            return None
        raise RuntimeError(f'game {number} did not start')
    s = One(client, number, r['game'], r)
    s.pid = process_of(s.game)
    for window in windows_of(s.pid):
        if not in_place(window, number):
            place(window, number)
    print(f'game {number:2} {s.about:16} ready after {r["seconds"]:5.1f} s, free {free_memory() / GB:.1f} GB', flush=True)
    return s


async def start_all(client: Client, wanted: int, profiles: list[str], at_once: int, ready: Callable, progress: Callable = lambda number: None) -> None:
    """Some at a time: as soon as one is ready, the next one starts. `ready` gets each game. Ends early if there's too little memory."""
    loading, unfinished, full, changed = set(), 0, False, anyio.Event()

    def tell() -> None:
        nonlocal changed
        changed.set()
        changed = anyio.Event()

    async def one(number: int) -> None:
        nonlocal unfinished, full
        s = None
        while not s and not full:
            loading.add(number)
            s = await start(client, number, profiles, progress(number))
            loading.remove(number)
            full = full or not s and not loading
            if not s and not full:
                await changed.wait()  # a game that has loaded leaves more room than one that is loading
        unfinished -= 1
        tell()
        if s:
            await ready(s)

    async with anyio.create_task_group() as starts:
        for number in range(1, wanted + 1):
            while unfinished >= at_once:
                await changed.wait()
            if full:
                break
            unfinished += 1
            starts.start_soon(one, number)


async def together(running: list[One], first_test: int, watch: Watch) -> None:
    loaded, begin = free_memory(), time.monotonic()
    async with anyio.create_task_group() as tests:
        for s in running:
            tests.start_soon(guarded, s, one_game, TESTS[(s.number + first_test - 2) % len(TESTS)])
    took = time.monotonic() - begin
    async with anyio.create_task_group() as marks:
        for s in running:
            marks.start_soon(guarded, s, alone)
    for s in running:
        errors = f'; {s.errors} error lines in its log' if s.errors else ''
        print(f'game {s.number:2} {s.about:16} {memory_of(s.pid):.1f} GB  {"; ".join(s.log)}{errors}', flush=True)
    print(f'{len(running)} tests at once in {took:.0f} s. Free with all games open {loaded / GB:.1f} GB, least {watch.least / GB:.1f} GB')


async def stop(client: Client, s: One) -> None:
    r = (await client.call_tool('mc_stop', {'game': s.game})).structured_content or {}
    s.stopped = r.get('result') == 'closed_by_itself'
    if not s.stopped:
        print(f'FAIL game {s.number} at its stop: {json.dumps(r)[:500]}', flush=True)


async def round_of(client: Client, wanted: int, profiles: list[str], first_test: int, at_once: int = 4) -> bool:
    """Whether everything was right, with all the games that were asked for."""
    watch, running = Watch(client), []

    async def ready(s: One) -> None:
        running.append(s)
        watch.games.add(s.game)

    print(f'== {wanted} games. Free memory: {free_memory() / GB:.1f} GB', flush=True)
    try:
        async with anyio.create_task_group() as background:
            background.start_soon(watch.run)
            begin = time.monotonic()
            await start_all(client, wanted, profiles, at_once, ready)
            running.sort(key=lambda s: s.number)
            print(f'{len(running)} games ready after {time.monotonic() - begin:.0f} s, {at_once} at a time', flush=True)
            await together(running, first_test, watch)
            with anyio.move_on_after(3):
                await watch.ask()  # nothing may have ended since the last one
            background.cancel_scope.cancel()
    finally:
        watch.close()
        with anyio.CancelScope(shield=True):
            async with anyio.create_task_group() as stopping:
                for s in running:
                    stopping.start_soon(stop, client, s)
    slow = [seconds for seconds in watch.status if seconds > 2]
    print(f'mc_status: {len(watch.status)} calls, slowest {max(watch.status, default=0):.2f} s, {len(slow)} over 2 s. Bad states: {watch.bad[:5]}')
    failed = sum(len(s.failed) + (not s.stopped) + (len(s.log) != 3) for s in running) + len(slow) + len(watch.bad)
    complete = len(running) == wanted
    print(f'{len(running)} of {wanted} games, {failed} failed{"" if complete else ", NOT COMPLETE"}\n', flush=True)
    return complete and not failed


async def main(profiles: list[str], rounds: list[int], first_test: int, at_once: int) -> bool:
    for one in profiles:  # before the first game starts
        profile = load_by_name(HOME / 'profiles', one.partition('@')[0])
        check_jvm_args(profile, [*JVM, f'-Xmx{one.partition("@")[2]}'])
        DirectStart(HOME, profile)
        if not profile.world:
            raise SystemExit(f'{profile.name} has no template world.')
    async with Client(StdioServerParameters(command=sys.executable, args=['-m', 'cake_minecraft_mcp', '--max-games', str(MOST)])) as client:
        for wanted in rounds:
            if not await round_of(client, wanted, profiles, first_test, at_once):
                return False
            await anyio.sleep(3)
    return True


def with_heap(text: str) -> str:
    if not re.fullmatch(r'[^@]+@\d+[MG]', text):
        raise argparse.ArgumentTypeError(f'{text}: name and heap are needed, such as fabric-1.20.4@768M')
    return text


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('profiles', nargs='+', type=with_heap)
    parser.add_argument('--rounds', default='2,4,8,12')
    parser.add_argument('--first-test', type=int, default=1, choices=range(1, 13), metavar='1-12', help='the test of the first game')
    parser.add_argument('--at-once', type=int, default=4, choices=range(1, MOST + 1), metavar=f'1-{MOST}', help='how many games start at the same time')
    given = parser.parse_args()
    sys.stdout.reconfigure(encoding='utf-8')
    ctypes.WinDLL('user32').SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))  # real pixels, like the games
    try:
        done = anyio.run(main, given.profiles, [int(one) for one in given.rounds.split(',')], given.first_test, given.at_once)
    except BridgeError as e:
        sys.exit(str(e))
    sys.exit(0 if done else 1)

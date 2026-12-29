"""One full session with every tool in a real game: the check behind `support: supported`.

    server/.venv/Scripts/python.exe tools/full_session.py <profile> [<profile> ...] [--without-gradle]

Each profile needs a template world, and the loader's own package in `allowed_calls`: net.fabricmc.loader,
net.minecraftforge.fml or net.neoforged.fml. The mod project must not change what vanilla blocks and keys do. The test
stands on a stone floor of its own, high up in the copy of that world. It takes about a minute for each game.
"""
from __future__ import annotations

import argparse
import json
import struct
import sys
import time
import zlib
from pathlib import Path

import anyio
from mcp import Client
from mcp.client.stdio import StdioServerParameters

Y = 100
CHEST, TABLE = [0, Y, 3], [2, Y, 3]
# The loader's list of mods: every version has one, so every version can show that a call works
MODS = {'fabric': {'class_name': 'net.fabricmc.loader.impl.FabricLoaderImpl', 'static_field': 'INSTANCE', 'method': 'isModLoaded'},
        'neoforge': {'class_name': 'net.neoforged.fml.ModList', 'static_field': 'INSTANCE', 'method': 'isLoaded'},
        'forge': {'class_name': 'net.minecraftforge.fml.ModList', 'static_field': 'INSTANCE', 'method': 'isLoaded'},
        'forge 1.12': {'class_name': 'net.minecraftforge.fml.common.Loader', 'method': 'isModLoaded'}}


class Session:
    def __init__(self, client: Client):
        self.client = client
        self.failed: list[str] = []

    async def call(self, tool: str, **args) -> dict:
        return (await self.client.call_tool('mc_' + tool, args)).structured_content or {}

    def check(self, what: str, ok: bool, seen: object) -> None:
        print(('ok   ' if ok else 'FAIL ') + what + ('' if ok else ': ' + json.dumps(seen, ensure_ascii=False)[:600]), flush=True)
        if not ok:
            self.failed.append(what)

    async def commands(self, *lines: str) -> None:
        for line in lines:
            await self.call('command', command=line, ticks=3)

    async def slots(self) -> dict[int, dict]:
        """Slot number -> slot, with an id that is good for the next click."""
        return {int(slot['id'].split('.s')[1]): slot for slot in (await self.call('screen')).get('slots', [])}

    async def widget(self, *beginnings: str) -> str:
        for one in (await self.call('screen')).get('widgets', []):
            if one['text'].startswith(beginnings):
                return one['id']
        return 'none'

    async def close(self) -> None:
        for _ in range(5):
            if not (await self.call('screen')).get('screen'):
                return
            await self.call('open_screen', close=True)


def shades(picture: str) -> int:
    """How many different bytes the picture's data has: 1 or 2 if it's all in one colour."""
    data, at, packed = Path(picture).read_bytes(), 8, b''
    while at < len(data):
        size, kind = struct.unpack('>I4s', data[at:at + 8])
        if kind == b'IDAT':
            packed += data[at + 8:at + 8 + size]
        at += size + 12
    return len(set(zlib.decompress(packed)))


def screen(result: dict) -> str | None:
    return (result.get('after') or {}).get('screen')


async def everything(s: Session, old: bool, mods: dict) -> None:
    """`old`: Minecraft 1.12, where some commands and screens have other names."""
    call, check = s.call, s.check
    # The player falls until the floor is there, so it lands in creative mode before it can be hurt
    await s.commands('gamemode creative', f'tp @p 0.5 {Y} 0.5 0 0', f'fill -4 {Y - 1} -4 4 {Y - 1} 6 stone', f'fill -4 {Y} -4 4 {Y + 4} 6 air',
                     f'tp @p 0.5 {Y} 0.5 0 0', 'gamemode survival', 'clear @p', f'setblock 0 {Y} 3 chest', f'setblock 2 {Y} 3 crafting_table')

    r = await call('command', command='say hello \u6e2c\u8a66')
    check('mc_command returns the chat', any('hello \u6e2c\u8a66' in line for line in r.get('chat', [])), r)
    r = await call('read_chat', position=0)
    check('mc_read_chat', any('hello \u6e2c\u8a66' in line for line in r.get('chat', [])), r)
    r = await call('wait_log', text='hello', limit_s=0)
    check('mc_wait_log finds a line from before', 'line' in r, r)

    await s.commands('give @p stone 5', 'give @p dirt 3')
    r = await call('use', block=CHEST)
    check('mc_use opens a chest', bool(screen(r)) and r['looking_at']['block'] == CHEST, r)
    slots = await s.slots()
    stone = [slot for slot in slots.values() if slot.get('item') == 'minecraft:stone']
    check('mc_screen shows the items', len(stone) == 1 and stone[0]['count'] == 5 and stone[0]['name'] == 'Stone', slots)
    r = await call('click', target=stone[0]['id'] if stone else 'none', shift=True)
    await anyio.sleep(0.3)
    slots = await s.slots()
    check('mc_click with shift moves a stack', slots[0].get('item') == 'minecraft:stone' and slots[0]['count'] == 5, [r, slots[0]])
    await call('click', target=slots[0]['id'])
    await call('click', target=(await s.slots())[1]['id'], button='right')
    await anyio.sleep(0.3)
    slots = await s.slots()
    check('mc_click with the right button puts one down', slots[1].get('count') == 1, slots[1])
    await call('click', target=slots[0]['id'])
    r = await call('type', key='escape')
    check('mc_type closes with escape', r.get('after') is not None and screen(r) is None, r)

    await s.commands('clear @p', 'give @p stone 5')
    r = await call('use', block=CHEST, side='north', sneak=True)
    found = await call('command', command=f'testforblock 0 {Y} 2 stone' if old else f'execute if block 0 {Y} 2 stone run say placed')
    check('mc_use sneaking places a block on the chest', any('placed' in line or 'Successfully found' in line for line in found.get('chat', [])), [r, found])
    r = await call('use', block=[0, Y, 60])
    check('mc_use refuses a block out of reach', r.get('error', {}).get('code') == 'NOT_IN_SIGHT', r)
    area = f'@p[x=-4,y={Y - 1},z=1.5,dx=8,dy=3,dz=5]' if not old else f'@p[x=-4,y={Y - 1},z=2,dx=8,dy=3,dz=5]'
    there = f'testfor {area}' if old else f'execute if entity {area} run say there'
    moved = [any('there' in line or 'Found' in line for line in (await call('command', command=there)).get('chat', []))]
    r = await call('use', key='key.forward', hold_ticks=20)
    moved.append(any('there' in line or 'Found' in line for line in (await call('command', command=there)).get('chat', [])))
    check('mc_use holds a key: the player walks', moved == [False, True] and r.get('held_ticks', 0) >= 20, [r, moved])  # more if the game was slow
    await s.commands('clear @p', 'give @p bow', 'give @p arrow 5', f'tp @p 0.5 {Y} 0.5 180 -30')
    r = await call('use', hold_ticks=25)
    opened = await call('use', key='key.inventory')
    arrows = [slot.get('count') for slot in (await s.slots()).values() if slot.get('item') == 'minecraft:arrow']
    check('mc_use shoots with a held bow', arrows == [4], [r, arrows])
    check('mc_use opens the screen of a key', bool(screen(opened)), opened)
    await s.close()

    await s.commands('clear @p', 'give @p stone 8', f'tp @p 0.5 {Y} 0.5 0 0')
    r = await call('play', steps=[{'look': [90, 60], 'keys': ['key.hotbar.1', 'key.use']}, {'look': [-90, 60], 'keys': ['key.use']}, {'keys': ['key.chat']},
                                  {'text': '/say pla'}, {'text': 'yed', 'enter': True}])
    found = [await call('command', command=f'testforblock {x} {Y} 0 stone' if old else f'execute if block {x} {Y} 0 stone run say placed') for x in (-1, 1)]
    said = (await call('read_chat', position=r.get('log_position', 0))).get('chat', [])
    check('mc_play turns, places two blocks and types', r.get('failed') == {} and all(any('placed' in line or 'Successfully found' in line for line in one.get('chat', [])) for one in found)
          and any('played' in line for line in said), [r, found, said])

    r = await call('open_screen', key='key.chat')
    check('mc_open_screen by key', screen(r) == ('GuiChat' if old else 'ChatScreen'), r)
    r = await call('type', text='/say typed Gr\u00f6\u00dfe')
    check('mc_type writes text', (r.get('focused') or {}).get('value', '').endswith('typed Gr\u00f6\u00dfe'), r)
    await call('type', key='a', ctrl=True)
    r = await call('type', text='/say new')
    check('mc_type with ctrl selects', (r.get('focused') or {}).get('value') == '/say new', r)
    await call('type', key='enter')
    r = await call('wait_log', text='] new', limit_s=5)
    check('mc_type sends with enter', 'line' in r, r)

    r = await call('type', key='escape')
    check('mc_type opens the pause menu', screen(r) in ('GuiIngameMenu', 'PauseScreen', 'GameMenuScreen'), r)
    r = await call('click', text='Options...')
    check('mc_click by text', 'Options' in (screen(r) or ''), r)
    await call('click', target=await s.widget('Controls'))
    await call('click', target=await s.widget('Key Binds'))  # up to 1.17 the list is on the screen before
    before = [one['text'] for one in (await call('screen')).get('widgets', [])]
    r = await call('scroll', notches=5)
    await anyio.sleep(0.3)
    after = [one['text'] for one in (await call('screen')).get('widgets', [])]
    check('mc_scroll moves a list', len(after) > 5 and before != after, [r, after])
    r = await call('screenshot')
    check('mc_screenshot shows more than one colour', r.get('width', 0) > 0 and shades(r['path']) > 20, r)
    await s.close()
    r = await call('call', method='getName', class_name='java.lang.Thread')
    check("mc_call refuses Java's own classes", r.get('error', {}).get('code') == 'CALLS_NOT_ALLOWED', r)
    for thread in ('server', 'client'):
        r = [await call('call', **mods, args=[mod], thread=thread) for mod in ('minecraft', 'no_such_mod')]
        check(f'mc_call on the {thread} thread', [one.get('value') for one in r] == [True, False], r)
    r = await call('status')
    game = r['games'][0]
    check('mc_status: everything available, back in the world', game['state'] == 'in_world' and game['screen'] is None and not game['not_available'], game)


async def run(profiles: list[str], without_gradle: bool) -> int:
    failed = 0
    async with Client(StdioServerParameters(command=sys.executable, args=['-m', 'cake_minecraft_mcp'])) as client:
        for profile in profiles:
            s, begin = Session(client), time.monotonic()
            game = await s.call('start', profile=profile, ignore_input=True, open_world=True, without_gradle=without_gradle)
            if 'error' in game:
                print(f'{profile}: {game["error"]["message"]}')
                failed += 1
                continue
            print(f'== {profile}: Minecraft {game["minecraft"]} {game["loader"]}, ready after {game["seconds"]} s')
            try:
                s.check('mc_start: mods and everything available', bool(game.get('mods')) and not game['not_available'], game)
                old = game['minecraft'].startswith('1.12')
                await everything(s, old, MODS['forge 1.12' if old else game['loader']])
            except (KeyError, IndexError, TypeError) as e:  # an answer without what the next step needs
                s.check('the session goes on to its end', False, f'{type(e).__name__}: {e} in line {e.__traceback__.tb_next.tb_lineno}')
            finally:
                r = await s.call('stop', game=game['game'])
            s.check('mc_stop', r.get('result') == 'closed_by_itself', r)
            print(f'{profile}: {len(s.failed)} failed, {time.monotonic() - begin:.0f} s\n')
            failed += len(s.failed)
    return failed


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('profiles', nargs='+')
    parser.add_argument('--without-gradle', action='store_true', help='start with the command of the last normal start')
    options = parser.parse_args()
    sys.stdout.reconfigure(encoding='utf-8')
    sys.exit(min(anyio.run(run, options.profiles, options.without_gradle), 100))

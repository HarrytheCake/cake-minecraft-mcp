"""Many games on the screen at once, each playing at random and faster than a person can, with a video of all of them.

    server/.venv/Scripts/python.exe tools/show.py <profile>@<heap> [<profile>@<heap> ...] --video <file.mp4> [--games 12] [--seconds 30]

Four games start at a time. A place in the grid stays black until its game is there, and each game plays from the moment it's ready:
it builds, digs, makes redstone work, moves items, clicks buttons or types in the chat, 20 steps a second, and never what another
game does at that moment (player.py). `--seconds` counts from when all games are ready. The profiles need what many_games.py needs, best with a flat template world. Windows only, with ffmpeg.
"""
from __future__ import annotations

import argparse
import ctypes
import ctypes.wintypes
import random
import sys
import threading
import time
from pathlib import Path

import anyio
import many_games
from many_games import GB, HEIGHT, WIDTH, One, Watch, alone, guarded, place, process_of, windows_of
from mcp import Client
from mcp.client.stdio import StdioServerParameters
from player import Player, Program
from screen_recorder import Backdrop, Recorder, raise_quietly

from cake_minecraft_mcp.direct import DirectStart
from cake_minecraft_mcp.launcher import check_jvm_args
from cake_minecraft_mcp.mcp_server import HOME
from cake_minecraft_mcp.profile import load_by_name
from cake_minecraft_mcp.system import free_memory

COLUMNS = 4
TITLE = 32  # height of a window's title bar
# Sound, but no music: it isn't ours to put into a video. Only two small lines of chat, until somebody types.
OPTIONS = {'soundCategory_master': 0.35, 'soundCategory_music': 0.0, 'chatScale': 0.6, 'chatHeightUnfocused': 0.0}


class Stage:
    """Puts each game's window into the grid and the video as soon as it exists."""

    def __init__(self, recorder: Recorder):
        self._recorder, self._end, self._games, self._shown, self._heard = recorder, threading.Event(), {}, set(), set()
        self._thread = threading.Thread(target=self._watch, daemon=True)
        self._thread.start()

    def progress(self, number: int):
        async def seen(_done, _total, message) -> None:
            game, colon, _ = (message or '').partition(': ')
            if colon:
                self._games[number] = game
        return seen

    def _watch(self) -> None:
        while not self._end.wait(0.25):
            for number, game in list(self._games.items()):
                process = process_of(game)
                if process and process not in self._heard:
                    self._heard.add(process)
                    self._recorder.listen(process)
                for window in windows_of(process):
                    if not self._fits(window):
                        place(window, number)
                    if window not in self._shown:
                        self._shown.add(window)
                        raise_quietly(window)
                        self._recorder.show(number - 1, window)

    @staticmethod
    def _fits(window: int) -> bool:
        inner = ctypes.wintypes.RECT()
        ctypes.windll.user32.GetClientRect(ctypes.c_void_p(window), ctypes.byref(inner))
        return (inner.right, inner.bottom) == (WIDTH, HEIGHT)

    def close(self) -> None:
        self._end.set()
        self._thread.join()


async def show(client: Client, wanted: int, profiles: list[str], seconds: float, seed: int, video: Path) -> bool:
    print(f'== {wanted} games, seed {seed}. Free memory: {free_memory() / GB:.1f} GB', flush=True)
    backdrop = Backdrop(WIDTH * COLUMNS, (HEIGHT + TITLE) * -(-wanted // COLUMNS))
    recorder = Recorder(video, WIDTH, HEIGHT, COLUMNS, wanted)
    stage, watch, players, program, begin = Stage(recorder), Watch(client), [], Program(), time.monotonic()
    try:
        async with anyio.create_task_group() as background:
            background.start_soon(watch.run)
            end = anyio.Event()
            async with anyio.create_task_group() as playing:
                async def ready(s: One) -> None:
                    players.append(p := Player(s, seed))
                    watch.games.add(s.game)
                    playing.start_soon(guarded, p, Player.on_and_on, program, end)

                await many_games.start_all(client, wanted, profiles, 4, ready, stage.progress)
                took = time.monotonic() - begin
                print(f'{len(players)} games ready after {took:.0f} s', flush=True)
                together = recorder.now()
                await anyio.sleep(seconds)
                end.set()
            await anyio.to_thread.run_sync(recorder.close)
            async with anyio.create_task_group() as marks:
                for s in players:
                    marks.start_soon(guarded, s, alone)
            background.cancel_scope.cancel()
    finally:
        watch.close()
        stage.close()
        with anyio.CancelScope(shield=True):
            async with anyio.create_task_group() as stopping:
                for s in players:
                    stopping.start_soon(many_games.stop, client, s)
        backdrop.close()
    players.sort(key=lambda s: s.number)
    for s in players:
        bad = [line for line in s.log if line.startswith('FAIL')]
        errors = f'; {s.errors} error lines in its log' if s.errors else ''
        print(f'game {s.number:2} {s.about:16} {s.actions:6} actions, {s.actions / max(s.busy, 0.1):.0f} a second while it plays; {len(s.log) - len(bad)} checks right; {sum(s.done.values())} things done'
              f'{"; not possible: " + str(s.problems) if s.problems else ""}{errors}{"".join(chr(10) + "   " + line for line in bad)}')
    print(f'Video: {recorder.problem or video}. Pictures a second of each window while all games play: {recorder.rates(together, together + seconds)}')
    slow = [one for one in watch.status if one > 2]
    print(f'Least free memory {watch.least / GB:.1f} GB. mc_status: {len(watch.status)} calls, slowest {max(watch.status, default=0):.2f} s. Bad states: {watch.bad[:5]}')
    failed = sum(len(s.failed) + (not s.stopped) for s in players) + len(slow) + len(watch.bad) + bool(recorder.problem)
    print(f'{len(players)} of {wanted} games, {sum(s.actions for s in players)} actions, {failed} failed')
    return len(players) == wanted and not failed


async def main(profiles: list[str], wanted: int, seconds: float, seed: int, video: Path) -> bool:
    for one in profiles:
        name, _, heap = one.partition('@')
        profile = load_by_name(HOME / 'profiles', name)
        check_jvm_args(profile, [*many_games.JVM, f'-Xmx{heap}'])
        DirectStart(HOME, profile)
    many_games.SMALL |= OPTIONS
    async with Client(StdioServerParameters(command=sys.executable, args=['-m', 'cake_minecraft_mcp', '--max-games', '12'])) as client:
        return await show(client, wanted, profiles, seconds, seed, video)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('profiles', nargs='+', type=many_games.with_heap)
    parser.add_argument('--games', type=int, default=12, choices=range(1, 13), metavar='1-12')
    parser.add_argument('--seconds', type=float, default=30)
    parser.add_argument('--seed', type=int, default=random.randrange(10**6))
    parser.add_argument('--video', type=Path, required=True)
    given = parser.parse_args()
    sys.stdout.reconfigure(encoding='utf-8')
    ctypes.WinDLL('user32').SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))  # real pixels, like the games
    sys.exit(0 if anyio.run(main, given.profiles, given.games, given.seconds, given.seed, given.video.resolve()) else 1)

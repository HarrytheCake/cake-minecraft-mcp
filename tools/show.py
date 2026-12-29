"""Many games on the screen at once, each playing at random and faster than a person can, with a video of all of them. At the end they play music.

    server/.venv/Scripts/python.exe tools/show.py <profile>@<heap> [<profile>@<heap> ...] --video <file.mp4> [--games 16] [--seconds 30] [--song <file.json>]

Four games start at a time. A place in the grid stays black until its game is there, and each game plays from the moment it's ready:
it builds, digs, makes redstone work, moves items, clicks buttons or types in the chat, 20 steps a second, and never what another
game does at that moment (player.py). `--seconds` counts from when all games are ready. After that they play a song together with the
sounds of what they do (orchestra.py). It fills a screen of 1920x1080 and stays in front of everything until it ends. The profiles need what many_games.py needs, best with a flat template world. Windows only, with ffmpeg.
"""
from __future__ import annotations

import argparse
import ctypes
import random
import sys
import threading
import time
from pathlib import Path

import anyio
import many_games
from many_games import COLUMNS, GB, HEIGHT, MOST, WIDTH, One, Watch, alone, guarded, in_place, place, process_of, windows_of
from mcp import Client
from mcp.client.stdio import StdioServerParameters
from orchestra import FIXED, PARTS, VOLUME, Orchestra
from player import Player, Program
from screen_recorder import Backdrop, Recorder, raise_quietly
from song import Song, load

from cake_minecraft_mcp.direct import DirectStart
from cake_minecraft_mcp.launcher import check_jvm_args
from cake_minecraft_mcp.mcp_server import HOME
from cake_minecraft_mcp.profile import load_by_name
from cake_minecraft_mcp.system import free_memory

SONG = Path(__file__).with_name('songs') / 'mountain-king.json'
# Sound, but no music: it isn't ours to put into a video. Only two small lines of chat, until somebody types.
OPTIONS = {'soundCategory_master': 0.35, 'soundCategory_music': 0.0, 'chatScale': 0.6, 'chatHeightUnfocused': 0.0,
           'maxFps': 60}  # a sound waits for the next picture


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
                    if not in_place(window, number):
                        place(window, number)
                    if window not in self._shown:
                        self._shown.add(window)
                        raise_quietly(window)
                        self._recorder.show(number - 1, window)

    def close(self) -> None:
        self._end.set()
        self._thread.join()


async def show(client: Client, wanted: int, profiles: list[str], seconds: float, seed: int, video: Path, song: Song | None, parts: tuple[str, ...]) -> bool:
    print(f'== {wanted} games, seed {seed}. Free memory: {free_memory() / GB:.1f} GB', flush=True)
    backdrop = Backdrop(WIDTH * COLUMNS, HEIGHT * -(-wanted // COLUMNS))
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
            if song:
                print(f'They play {song.title} ({song.by}), {song.seconds:.0f} s', flush=True)
                await Orchestra(players, song, recorder, parts).perform()
            await anyio.to_thread.run_sync(recorder.close)
            async with anyio.create_task_group() as marks:
                for s in players:
                    marks.start_soon(guarded, s, alone)
            background.cancel_scope.cancel()
    finally:
        watch.close()
        stage.close()
        recorder.abandon()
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


async def main(profiles: list[str], wanted: int, seconds: float, seed: int, video: Path, song: Song | None, parts: tuple[str, ...]) -> bool:
    if wrong := set(parts) - set(PARTS):
        raise SystemExit(f'There is no part {", ".join(sorted(wrong))}. Known: {", ".join(PARTS)}.')
    for one in profiles:
        name, _, heap = one.partition('@')
        profile = load_by_name(HOME / 'profiles', name)
        check_jvm_args(profile, [*many_games.JVM, f'-Xmx{heap}'])
        DirectStart(HOME, profile)
    many_games.SMALL |= OPTIONS
    if song:
        many_games.SMALL |= VOLUME
        many_games.OWN |= {number: FIXED[part] for number, part in enumerate(parts, 1) if part in FIXED}
    async with Client(StdioServerParameters(command=sys.executable, args=['-m', 'cake_minecraft_mcp', '--max-games', str(MOST)])) as client:
        return await show(client, wanted, profiles, seconds, seed, video, song, parts)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('profiles', nargs='+', type=many_games.with_heap)
    parser.add_argument('--games', type=int, default=MOST, choices=range(1, MOST + 1), metavar=f'1-{MOST}')
    parser.add_argument('--seconds', type=float, default=30)
    parser.add_argument('--seed', type=int, default=random.randrange(10**6))
    parser.add_argument('--song', type=Path, default=SONG, help='see song.py; - for none')
    parser.add_argument('--parts', default=','.join(PARTS), help='one part for each game; who plays which is decided when they tune up')
    parser.add_argument('--video', type=Path, required=True)
    given = parser.parse_args()
    sys.stdout.reconfigure(encoding='utf-8')
    ctypes.WinDLL('user32').SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))  # real pixels, like the games
    sys.exit(0 if anyio.run(main, given.profiles, given.games, given.seconds, given.seed, given.video.resolve(),
                                None if str(given.song) == '-' else load(given.song), tuple(given.parts.split(','))) else 1)

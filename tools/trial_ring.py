"""THROWAWAY: sixteen games of 1.12.2 around an empty 3x3 play a song at 18.4 ticks a second.
CAKE_TICKS_A_SECOND=18.4 trial_ring.py <score.json> <folder> <first bar> <bars> [games]"""
import ctypes
import json
import math
import os
import shutil
import sys
import threading
import time
from pathlib import Path
from statistics import median

import anyio
import many_games
import orchestra
import show
import song
from many_games import GB, guarded
from mcp import Client
from mcp.client.stdio import StdioServerParameters
from orchestra import Musician, Orchestra
from player import Player
from screen_recorder import MS, Backdrop, Recorder
from song import Song, best_start

from cake_minecraft_mcp.direct import copy_run_folder  # noqa: F401
from cake_minecraft_mcp.mcp_server import HOME
from cake_minecraft_mcp.system import free_memory

RATE = os.environ['CAKE_TICKS_A_SECOND']
RING = [n for n in range(25) if n // 5 in (0, 4) or n % 5 in (0, 4)]
many_games.WIDTH, many_games.HEIGHT, many_games.COLUMNS = 384, 216, 5
many_games.spot = lambda number: (RING[number - 1] % 5 * 384, RING[number - 1] // 5 * 216)
# clockwise from the top left would mix the parts; so they are placed by hand, melody at the top, drums at the bottom
PARTS = ('bell', 'harp', 'xylophone', 'flute', 'chord1',
         'rocket', 'chord2',
         'gate', 'bass',
         'button', 'glass',
         'piston', 'kick', 'hat', 'snare', 'door')
orchestra.BELOW |= {'kick': ('stone', 'stone', 'basedrum'), 'snare': ('sand', 'sand', 'snare'), 'hat': ('glass', 'glass', 'hat')}
orchestra.STANDS += [(x, 2, 4) for x in range(-2, 3)]
VOLUME = {'soundCategory_master': 0.5, 'soundCategory_record': 1.0, 'soundCategory_block': 0.8, 'soundCategory_neutral': 0.8, 'soundCategory_player': 0.8, 'soundCategory_ambient': 0.8,
          'soundCategory_music': 0.0, 'soundCategory_weather': 0.0}
many_games.SMALL |= VOLUME | {'overrideWidth': 384, 'overrideHeight': 216, 'chatScale': 0.6, 'chatHeightUnfocused': 0.0, 'maxFps': 60, 'renderDistance': 3, 'fov': 0.0, 'renderClouds': 'false'}
# the melody is to be heard above the rest: each game has its own master volume
LOUD = {'harp': 1.0, 'flute': 0.9, 'bell': 0.5, 'xylophone': 0.35, 'chord1': 0.3, 'chord2': 0.3, 'bass': 0.3, 'kick': 0.35, 'snare': 0.28, 'hat': 0.3,
        'piston': 0.6, 'door': 0.5, 'button': 0.35, 'gate': 0.25, 'glass': 0.3, 'rocket': 0.35}
TICK_MS = 1000 / float(RATE)
prepare = many_games.prepare


def with_tempo(profile_name: str, copy: int, own: dict) -> None:
    prepare(profile_name, copy, own | {'soundCategory_master': LOUD[PARTS[copy - 81]]})
    run = HOME / 'copies' / f'{profile_name}-{copy}'
    (run / 'cake-tempo.txt').write_text(RATE)
    (run / 'cake-tempo.log').unlink(missing_ok=True)


many_games.prepare = with_tempo


class RingRecorder(Recorder):
    """Cells of a 5x5 grid by the game's number, and it keeps the sound of each game."""

    def __init__(self, video: Path, sounds: Path):
        super().__init__(video, 384, 216, 5, 25)
        self.keep = sounds

    def show(self, cell: int, window: int) -> None:
        super().show(RING[cell], window)

    def _put_together(self, taken, seconds):
        self.keep.mkdir(parents=True, exist_ok=True)
        for old in self.keep.glob('*.raw'):
            old.unlink()
        for _, file in self._sounds:
            shutil.copy2(file, self.keep)
        return super()._put_together(taken, seconds)


def note_memory(recorder: RingRecorder, players: list, end: threading.Event, log: Path) -> None:
    """Every 5 s: free memory, what the games and the recorders hold, and how many recordings still grow."""
    before = {}
    with open(log, 'w', encoding='utf-8') as out:
        while not end.wait(5):
            sizes = {str(file): file.stat().st_size for _, file, _ in list(recorder._pictures) if file.exists()}
            games = [many_games.memory_of(p.pid) for p in list(players)]
            films = [many_games.memory_of(one.pid) for one, _, _ in list(recorder._pictures)]
            print(f'{time.strftime("%H:%M:%S")} free {free_memory() / GB:5.2f}  games {len(games):2} sum {sum(games):5.2f} most {max(games, default=0):.2f}  films {len(films):2} sum {sum(films):5.2f} most {max(films, default=0):.2f}'
                  f'  growing {sum(size > before.get(name, 0) for name, size in sizes.items()):2}', file=out, flush=True)
            before = sizes


class Ring(Orchestra):
    lead = 3

    async def also(self, start: float) -> None:
        """What the other games do, from this moment on."""

    async def take_seats(self) -> None:
        self.musicians = [Musician(p, part, sorted({note for _, note in self.song.parts[part]} - {None}))
                          for p, part in zip(self.players, self.parts, strict=False) if self.song.parts.get(part)]

    def shift(self, m: Musician, more: float) -> None:
        """This game's ticks come so many seconds later from now on."""
        m.shift = getattr(m, 'shift', 0) + more * 1000
        m.shift = (m.shift + TICK_MS / 2) % TICK_MS - TICK_MS / 2
        (m.player.run_folder / 'cake-tempo.txt').write_text(f'{RATE} {m.shift:.2f} ms')

    async def together(self) -> None:
        """The sounds of all games on one grid: a game whose sounds take longer has earlier ticks."""
        clocks = [m.clock for m in self.musicians if m.clock.phase is not None]
        angles = [c.phase * math.tau / song.TICK for c in clocks]
        middle = math.atan2(sum(map(math.sin, angles)), sum(map(math.cos, angles))) % math.tau * song.TICK / math.tau
        for m in self.musicians:
            if m.clock.phase is not None:
                self.shift(m, (middle - m.clock.phase + song.TICK / 2) % song.TICK - song.TICK / 2)
                m.clock.phase = middle
        await anyio.sleep(4)

    async def _play(self, m: Musician, start: float) -> None:
        first = self.song.parts[m.part][0][0]  # some parts are silent for a minute at the beginning
        await anyio.sleep(max(0, start + first - 5 - time.time()))
        await super()._play(m, start)

    async def _correct(self, m: Musician, planned: list[float]) -> None:
        await anyio.sleep(max(0, planned[-1] - m.clock.delay - 0.4 - time.time()))
        planned = [one for one in planned if one < time.time() - 0.15]
        if len(planned) < 4:
            return
        begin = planned[0] - 0.2
        loud = self.recorder.loudness(m.player.pid, self.recorder.at(begin), self.recorder.at(time.time()))
        late = [found / 1000 + begin - one for one in planned if (found := song.onset(loud, int((one - begin) * 1000) - 50, int((one - begin) * 1000) + 50)) is not None]
        if len(late) >= 4 and abs(median(late)) > 0.004:
            self.shift(m, -0.7 * median(late))
            m.clock.delay += 0.3 * median(late)
            self.corrected += 1

    async def perform(self) -> None:
        await self.take_seats()
        for m in self.musicians:
            m.player.now = f'part {m.part}'
        await self._all(Musician.get_ready)
        await self.tune(self.musicians)
        for _ in range(4):
            if again := [m for m in self.musicians if not m.clock]:
                await self._all(Musician.again)
                await self.tune(again)
        for m in self.musicians:
            m.player.check('tunes up', m.clock is not None)
        if missing := [m.part for m in self.musicians if not m.clock]:
            raise RuntimeError(f'not tuned: {missing}')
        await self._all(Musician.again)
        await self.together()
        self.start = best_start(time.time() + self.lead, [(self.song.parts[m.part], m.clock) for m in self.musicians])
        async with anyio.create_task_group() as both:
            both.start_soon(self.also, self.start)
            await self._all(lambda m: self._play(m, self.start))
        await anyio.sleep(max(0, self.start + self.song.seconds + 2 - time.time()))
        self._listen_back(self.start)


async def main(score: Path, folder: Path, first: int, bars: int, games: int) -> None:
    sixteenth, given = 2 / float(RATE), json.loads(score.read_text())
    parts = {part: [(round((k - first * 16) * sixteenth, 5), note) for k, note in hits if first * 16 <= k < (first + bars) * 16] for part, hits in given.items()}
    piece = Song(score.stem, '', bars * 16 * sixteenth, {part: hits for part, hits in parts.items() if hits})
    name = f'ring-{first}-{bars}'
    print(f'{games} games, {piece.seconds:.1f} s of music, free memory {free_memory() / GB:.1f} GB', flush=True)
    async with Client(StdioServerParameters(command=sys.executable, args=['-m', 'cake_minecraft_mcp', '--max-games', '16'], env=dict(os.environ))) as client:
        backdrop, recorder = Backdrop(1920, 1080), RingRecorder(folder / f'{name}.mp4', folder / f'{name}-sounds')
        stage, watch, players, begin = show.Stage(recorder), many_games.Watch(client), [], time.monotonic()
        end = threading.Event()
        threading.Thread(target=note_memory, args=(recorder, players, end, folder / f'{name}-memory.txt'), daemon=True).start()
        try:
            async with anyio.create_task_group() as background:
                background.start_soon(watch.run)

                async def ready(s) -> None:
                    p = Player(s, 1)
                    players.append(p)
                    watch.games.add(s.game)

                    async def stand(p: Player) -> None:
                        p.now = 'gets ready'
                        await p.quick('gamemode creative', 'time set day', 'weather clear', 'gamerule doDaylightCycle false', 'gamerule doMobSpawning false')
                    await guarded(p, stand)

                await many_games.start_all(client, games, ['forge-1.12.2@320M'], 5, ready, stage.progress)
                print(f'{len(players)} games ready after {time.monotonic() - begin:.0f} s, free memory {free_memory() / GB:.1f} GB', flush=True)
                together = recorder.now()
                ring = Ring(players, piece, recorder, PARTS)
                await ring.perform()
                heard = recorder.at(ring.start)
                pids = {m.part: m.player.pid for m in ring.musicians}
                memory = [round(many_games.memory_of(p.pid), 2) for p in players]
                until = recorder.now()
                await anyio.to_thread.run_sync(recorder.close)
                background.cancel_scope.cancel()
            print('films ended with', [one.returncode for one, _, _ in recorder._pictures])
            (folder / f'{name}.json').write_text(json.dumps(dict(song_begins_in_the_sounds=heard, video_is_cut_by=recorder.cut, processes=pids, seconds=piece.seconds)))
            print(f'Video: {recorder.problem or recorder.video}. Pictures a second: {[r for n, r in enumerate(recorder.rates(together, until)) if n in RING]}. The song begins at {heard - recorder.cut:.2f} s')
            print(f'memory of each game {memory}, least free {watch.least / GB:.1f} GB, bad states {watch.bad[:3]}')
            for p in sorted(players, key=lambda p: p.number):
                for line in p.log:
                    if line.startswith('FAIL'):
                        print(p.number, line[:400])
        finally:
            end.set()
            watch.close()
            stage.close()
            recorder.abandon()
            with anyio.CancelScope(shield=True):
                async with anyio.create_task_group() as stopping:
                    for s in players:
                        stopping.start_soon(many_games.stop, client, s)
            backdrop.close()
            for n in range(1, games + 1):
                run = HOME / 'copies' / f'forge-1.12.2-{80 + n}'
                (run / 'cake-tempo.txt').unlink(missing_ok=True)
                if (run / 'cake-tempo.log').exists():
                    print(80 + n, (run / 'cake-tempo.log').read_text().splitlines()[-1])


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    ctypes.WinDLL('user32').SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
    anyio.run(main, Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve(), int(sys.argv[3]), int(sys.argv[4]), int(sys.argv[5]) if len(sys.argv) > 5 else 16)

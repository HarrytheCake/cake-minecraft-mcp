"""THROWAWAY: all twenty-five games at once. The outer sixteen play the song, the inner nine show the video.
CAKE_TICKS_A_SECOND=18.4 trial_show.py <score.json> <folder with the scenes> <first bar> <bars> [numbers of the games, such as 2,3,20-25]"""
import ctypes
import ctypes.wintypes
import json
import shutil
import subprocess
import sys
import threading
import time
from pathlib import Path

import anyio
import many_games
import orchestra
import show
import trial_ring as ring
from many_games import GB, OWN, guarded, in_place, place, process_of, windows_of
from mcp import Client
from mcp.client.stdio import StdioServerParameters
from player import Player
from screen_recorder import FPS, NO_WINDOW, Backdrop, Recorder, raise_quietly
from song import Song

from cake_minecraft_mcp.mcp_server import HOME
from cake_minecraft_mcp.system import free_memory

ROOT = Path(__file__).parents[1]
OLD, NEW, NEWEST = 'forge-1.12.2', 'trial-1.21.1', 'fabric-26.4.1'
# the author's third set of sounds: glowstone below the melody, emerald below the arpeggio
orchestra.BELOW |= {'harp': ('glowstone', 'glowstone', 'pling'), 'xylophone': ('emerald_block', 'emerald_block', 'bit')}
LOUD = ring.LOUD | {'harp': 0.8, 'xylophone': 0.36}
SCENES = ('bulbs-night', 'trapdoors', 'builder', 'teleport', 'map', 'cushions-mono', 'sheep-face', 'container', 'lamp-day')
CELL = [*ring.RING, *(n for n in range(25) if n not in ring.RING)]  # by the game's number - 1
many_games.spot = lambda number: (CELL[number - 1] % 5 * 384, CELL[number - 1] // 5 * 216)
KIND = {'bulbs-night': NEW, 'lamp-day': NEW, 'cushions-mono': NEWEST}
HEAP = {OLD: '288M', NEW: '512M', NEWEST: '560M'}
BIG = {'teleport': '512M', 'map': '384M', 'builder': '448M'}
GAMES = [f'{NEW if part in ("harp", "xylophone") else OLD}@{HEAP[NEW if part in ("harp", "xylophone") else OLD]}' for part in ring.PARTS] + \
        [f'{KIND.get(scene, OLD)}@{BIG.get(scene) or HEAP[KIND.get(scene, OLD)]}' for scene in SCENES]
MODS = {OLD: ('trial-stage/stage-trial-old.jar', 'trial-container/massive-trial.jar'), NEW: ('trial-stage/stage-trial-new.jar',), NEWEST: ('trial-cushion/cushion-trial.jar',)}
TICK = 1000 / float(ring.RATE)  # ms
# When a scene's first tick comes, in ticks after the song's beginning: what it sets is seen a moment later
AHEAD = dict.fromkeys(SCENES, -1) | {'builder': -3}
LOW = 22  # 26.4.1 makes no window lower than 240, so its lower edge lies behind the game below it
for number, part in enumerate(ring.PARTS, 1):
    OWN[number] = {'soundCategory_master': LOUD[part]}
for number in range(17, 26):
    OWN[number] = {'soundCategory_master': 0.0, 'fovEffectScale': 0.0, 'renderClouds': 'false'}


def with_mods(profile: str, copy: int, own: dict) -> None:
    ring.prepare(profile, copy, own)
    run = HOME / 'copies' / f'{profile}-{copy}'
    (run / 'mods').mkdir(exist_ok=True)
    for jar in MODS[profile]:
        shutil.copy2(ROOT / jar, run / 'mods')
    (run / 'cake-tempo.txt').write_text(f'{ring.RATE} 0.00 ms')
    for old in ('cake-tempo.log', 'stage-result.json', 'massive-result.json', 'cushion-ask.txt', 'cake-volume.txt'):
        (run / old).unlink(missing_ok=True)
    (run / 'stage-built.txt').write_text('')


many_games.prepare = with_mods


def without_borders(window: int, number: int) -> bool:
    if number == LOW:
        user32.GetWindowRect(window, ctypes.byref(at := ctypes.wintypes.RECT()))
        return (at.left, at.top) == many_games.spot(number) and not user32.GetWindowLongW(window, -16) & many_games.BORDERS
    return in_place(window, number) and not user32.GetWindowLongW(window, -16) & many_games.BORDERS


user32 = ctypes.WinDLL('user32')
user32.GetWindowLongW.argtypes, user32.GetWindowRect.argtypes = [ctypes.c_void_p, ctypes.c_int], [ctypes.c_void_p, ctypes.c_void_p]
many_games.in_place = without_borders  # a new window in the middle of the screen is at the middle game's place by chance


class ScreenRecorder(Recorder):
    """One recording of the whole screen, for twenty-five take 2 GB more; and one of each game's sound."""

    def __init__(self, video: Path, sounds: Path):
        super().__init__(video, 1920, 1080, 1, 1)
        self.keep = sounds
        file = Path(self._folder.name) / 'screen.mkv'
        self._pictures.append((subprocess.Popen(
            ['ffmpeg', '-v', 'error', '-f', 'lavfi', '-i', f'gfxcapture=monitor_idx=0:max_framerate={FPS}:capture_cursor=0:width=1920:height=1080',
             '-vf', f"hwdownload,format=bgra,setpts='(RTCTIME-{self._began})/(TB*1000000)'", '-fps_mode', 'passthrough', '-c:v', 'libx264', '-preset', 'ultrafast',
             '-crf', '14', '-threads', '3', '-pix_fmt', 'yuv420p', str(file)], stdin=subprocess.PIPE, stderr=subprocess.DEVNULL, creationflags=NO_WINDOW), file, 0))

    def show(self, cell: int, window: int) -> None:
        pass

    def _put_together(self, taken, seconds):
        self.keep.mkdir(parents=True, exist_ok=True)
        for old in self.keep.glob('*.raw'):
            old.unlink()
        for _, file in self._sounds:
            shutil.copy2(file, self.keep)
        return super()._put_together(taken, seconds)


class Stage(show.Stage):
    settled = False  # from then on the low window isn't raised any more, so the one below it stays before it

    def _watch(self) -> None:
        rounds = 0
        while not self._end.wait(0.25):
            rounds += 1
            for number, game in sorted(self._games.items(), key=lambda one: one[0] != LOW):
                process = process_of(game)
                if process and process not in self._heard:
                    self._heard.add(process)
                    if number <= 16:
                        self._recorder.listen(process)
                for window in windows_of(process):
                    if not without_borders(window, number):
                        place(window, number)
                    if window not in self._shown or rounds % 12 == 0 and not (self.settled and number == LOW):  # the server keeps new windows in the background, sometimes after this
                        self._shown.add(window)
                        raise_quietly(window)


class Scene:
    """One of the inner games: gets ready, and then plays its ninth from a given moment."""

    def __init__(self, player: Player, name: str, folder: Path):
        self.player, self.name, self.folder = player, name, folder
        self.small, self.run, self.y, self.answer = (folder / name / '32x18.bin').as_posix(), player.run_folder, 0, None

    async def raw(self, operation: str, limit_s: float = 60, **arguments) -> dict:
        return await self.player.call('raw', operation=operation, arguments=arguments, limit_s=limit_s)

    async def do(self, *commands: str) -> None:
        for one in commands:
            r = await self.raw('command', command=one)
            if 'error' in r:
                self.player.check(f'command {one[:60]}', False, r)
            await anyio.sleep(0.15)

    async def wall(self, z: int, first: str, second: str) -> None:
        await self.do('stage hud on', f'replaceitem entity @p slot.hotbar.0 {first}', f'replaceitem entity @p slot.hotbar.1 {second}', f'tp @p 0.5 14 {z + 15} 180 0')
        await self.raw('reach', blocks=40)
        await anyio.sleep(1.5)
        await self.do(f'fill -22 4 {z} 21 27 {z} concrete 7')
        if 'HOLE' in ring.os.environ:  # a test: something takes three layers away again and again
            await self.do('setblock 24 4 60 repeating_command_block 0 replace {Command:"fill -4 12 60 3 17 62 air",auto:1b}')

    async def built(self, word: str, seconds: float) -> None:
        with anyio.move_on_after(seconds):
            while word not in (self.run / 'stage-built.txt').read_text():
                await anyio.sleep(0.3)

    async def get_ready(self) -> None:
        p, do = self.player, self.do
        p.now = self.name
        if self.name == 'cushions-mono':
            await do('gamemode creative', 'time set 6000', 'weather clear', 'tp @p 0.5 -50 0.5')
            await anyio.sleep(1.5)
            (self.run / 'cushion-ask.txt').write_text('build mono')
            return
        await do('gamerule sendCommandFeedback false', 'gamerule logAdminCommands false', 'gamerule doDaylightCycle false', 'gamerule doMobSpawning false', 'weather clear',
                 'gamemode creative', 'time set 6000', 'difficulty peaceful')
        match self.name:
            case 'map':
                await do('tp @p 0.5 20 306 180 0')
                await anyio.sleep(1.5)
                await do('fill -8 6 300 8 18 300 planks 5', 'fill -8 8 301 8 8 310 planks 1', 'fill -8 9 301 8 9 310 snow_layer 3', f'tp @p 0.5 9.375 {301.07 + 1.205} 180 0', 'stage hud off')
                await anyio.sleep(1)
                r = await self.raw('map_wall', columns=3, rows=2, width=384, height=216, x=-1, y=10, z=301, file=str(self.folder / 'map/pictures.bin'))
                p.check('the maps hang', 'pictures' in r, r)
            case 'builder':
                await self.wall(0, 'concrete 64 15', 'snow 64')
                await do('stage fov 30', f'tp @p 0.5 {6 + 9 - 1.62:.2f} 31.4 180 0')
            case 'teleport':
                await do('tp @p 0.5 60 -190 180 0')
                await anyio.sleep(2)
                p.check('the walls are asked for', True, await self.raw('command', 150, command=f'stage walls -16 6 -208 {self.small}'))
                await self.built('walls', 150)
                print('teleport:', (self.run / 'stage-built.txt').read_text(), flush=True)
                await anyio.sleep(1)
                count = -(-len(Path(self.small).read_bytes()) // 576 // 12)
                for column in (*range(min(count, 12)), 0):  # so that nothing has to be loaded for the first time as the show begins
                    await do(f'tp @p 0.5 {100 if column else 13.38} {-208 - column * 16 + 12.25} 180 0')
                    await anyio.sleep(0.25)
            case 'trapdoors':
                await do('tp @p 1000.5 40 400.5')
                await anyio.sleep(1.5)
                await do('stage build trapdoors')
            case 'sheep-face':
                await do('tp @p 1100.5 40 400.5')
                await anyio.sleep(1.5)
                await do('stage build sheep-face')
            case 'container':
                await do('massive open 32 18 12 0')
            case 'bulbs-night':
                await do('time set 18000', 'tp @p 600.5 -50 400.5')
                await anyio.sleep(1.5)
                await do('stage build')
            case 'lamp-day':
                await do('tp @p 300.5 -50 400.5')
                await anyio.sleep(1.5)
                await do('stage lamps')

    async def play(self, zero: int) -> None:
        """`zero`: the tick at which the song begins, in nanoseconds of System.nanoTime()."""
        start, seconds = zero + round(AHEAD[self.name] * TICK * 1e6), len(Path(self.small).read_bytes()) / 576 * 2 * TICK / 1000 + 30
        video, result = Path(self.small).read_bytes(), 'stage-result.json'
        match self.name:
            case 'map':
                self.answer = await self.raw('map_play', seconds, ticks=2, stride=1, start=str(start))
            case 'builder':
                frames = [''.join(map(str, video[n * 576:(n + 1) * 576])) for n in range(0, len(video) // 576, 2)]
                self.answer = await self.raw('fast_build', seconds + 90, frames=frames, width=32, height=18, x=-16, y=6, z=0, ticks=4, build_ticks=2, distance=29.4, start=str(start))
            case 'container':
                await self.do(f'massive play 2 {start}@{self.small}')
                result = 'massive-result.json'
            case 'cushions-mono':
                (self.run / 'cushion-ask.txt').write_text(f'play 2 {start}@{self.small}')
            case 'lamp-day':
                await anyio.sleep(max(0, (start - time.perf_counter_ns()) / 1e9 - 4.5))
                await self.do('stage go')
                await self.built('lit', 4)
                await self.do(f'stage play 2 {start}@{self.small}')
            case _:
                await self.do(f'stage play 2 {start}@{self.small}')
        if self.answer is None:
            found = self.run / result
            with anyio.move_on_after(seconds):
                while not found.exists():
                    await anyio.sleep(0.5)
                await anyio.sleep(0.3)
                self.answer = json.loads(found.read_text())


class All(ring.Ring):
    lead, scenes, louder, first = 9, [], {}, 0

    async def _correct(self, m, planned) -> None:
        if m.player.old:  # the others' ticks are exact, and their long notes hide where the next one begins
            await super()._correct(m, planned)

    async def also(self, start: float) -> None:
        now, clock = time.time(), time.perf_counter_ns()
        self.zero = round((clock + (start - now) * 1e9) / (TICK * 1e6)) * round(TICK * 1e6 * 1000) // 1000
        for m in self.musicians:  # louder where the original is: [[sixteenth, factor], ...]
            if found := [(k - self.first * 16, f) for k, f in self.louder.get(m.part, [])]:
                early = max((one for one in found if one[0] <= 0), default=(0, 1))
                text = ' '.join(f'{self.zero + round(k * 2 * TICK * 1e6)}:{min(1000, round(1000 * LOUD[m.part] * f))}' for k, f in [(-20, early[1]), *(one for one in found if one[0] > 0)])
                (m.player.run_folder / 'cake-volume.new').write_text(text)
                (m.player.run_folder / 'cake-volume.new').replace(m.player.run_folder / 'cake-volume.txt')
        async with anyio.create_task_group() as playing:
            for scene in self.scenes:
                playing.start_soon(guarded, scene.player, lambda _p, s=scene: s.play(self.zero))


async def start_again(client: Client, number: int, progress=None, limits=(90, 90, 90, 120)):
    """A game that can't enter its world, because it was too slow to log in, would wait there for ever: it is closed and started anew."""
    for limit in limits:
        with anyio.move_on_after(limit):
            return await many_games.start(client, number, GAMES, progress)
        print(f'game {number} is not ready after {limit} s: it starts again', flush=True)
        await anyio.sleep(8)  # until the first one has closed
    raise RuntimeError(f'game {number} did not start')


def gpu() -> str:
    return subprocess.run(['nvidia-smi', '--query-gpu=memory.used,utilization.gpu', '--format=csv,noheader'], capture_output=True, text=True, creationflags=NO_WINDOW).stdout.strip()


async def main(score: Path, folder: Path, first: int, bars: int, wanted: list[int]) -> None:
    sixteenth, given = 2 / float(ring.RATE), json.loads(score.read_text())
    parts = {part: [(round((k - first * 16) * sixteenth, 5), note) for k, note in hits if first * 16 <= k < (first + bars) * 16] for part, hits in given.items()}
    piece = Song(score.stem, '', bars * 16 * sixteenth, {part: hits for part, hits in parts.items() if hits})
    name = f'show-{first}-{bars}-{len(wanted)}'
    print(f'{len(wanted)} games, {piece.seconds:.1f} s of music, free memory {free_memory() / GB:.1f} GB', flush=True)
    async with Client(StdioServerParameters(command=sys.executable, args=['-m', 'cake_minecraft_mcp', '--max-games', '25'], env=dict(ring.os.environ))) as client:
        backdrop, recorder = Backdrop(1920, 1080), ScreenRecorder(folder / f'{name}.mp4', folder / f'{name}-sounds')
        stage, watch, players, scenes, begin = Stage(recorder), many_games.Watch(client), [], [], time.monotonic()
        end, loading = threading.Event(), set()
        threading.Thread(target=ring.note_memory, args=(recorder, players, end, folder / f'{name}-memory.txt'), daemon=True).start()
        try:
            async with anyio.create_task_group() as background:
                background.start_soon(watch.run)
                places = anyio.Semaphore(5)

                async def one(number: int) -> None:
                    async with places:
                        while True:
                            loading.add(number)
                            s = await start_again(client, number, stage.progress(number))
                            loading.discard(number)
                            if s or not loading:
                                break
                            await anyio.sleep(4)
                    if not s:
                        print(f'game {number} has no room', flush=True)
                        return
                    p = Player(s, 1)
                    players.append(p)
                    watch.games.add(s.game)

                    async def stand(p: Player) -> None:
                        p.now = 'gets ready'
                        if number > 16:
                            scenes.append(scene := Scene(p, SCENES[number - 17], folder))
                            await scene.get_ready()
                        else:
                            await p.quick('gamemode creative', 'time set day', 'weather clear', 'gamerule doDaylightCycle false', 'gamerule doMobSpawning false')
                    await guarded(p, stand)

                async with anyio.create_task_group() as starts:
                    for number in sorted(wanted, key=lambda n: (GAMES[n - 1].startswith(OLD), n)):  # those that need most come first
                        starts.start_soon(one, number)
                        await anyio.sleep(0.1)
                stage.settled = True
                players.sort(key=lambda p: p.number)
                print(f'{len(players)} games ready after {time.monotonic() - begin:.0f} s, free memory {free_memory() / GB:.1f} GB, graphics {gpu()}', flush=True)
                together = recorder.now()
                outer = [p for p in players if p.number <= 16]
                concert = All(outer, piece, recorder, tuple(ring.PARTS[p.number - 1] for p in outer))
                concert.scenes, concert.first = scenes, first
                concert.louder = json.loads(found.read_text()) if (found := score.with_name('volume.json')).exists() else {}
                await concert.perform()
                heard, graphics = recorder.at(concert.start), gpu()
                pids = {m.part: m.player.pid for m in concert.musicians}
                memory = {p.number: round(many_games.memory_of(p.pid), 2) for p in players}
                until = recorder.now()
                await anyio.to_thread.run_sync(recorder.close)
                background.cancel_scope.cancel()
            print('film ended with', [one.returncode for one, _, _ in recorder._pictures])
            (folder / f'{name}.json').write_text(json.dumps(dict(song_begins_in_the_sounds=heard, video_is_cut_by=recorder.cut, processes=pids, seconds=piece.seconds,
                                                                 scenes={s.name: s.answer for s in scenes})))
            print(f'Video: {recorder.problem or recorder.video}. Pictures a second: {recorder.rates(together, until)}. The song begins at {heard - recorder.cut:.3f} s')
            print(f'memory {memory}, least free {watch.least / GB:.1f} GB, graphics {graphics}, bad states {watch.bad[:3]}')
            for s in scenes:
                a = s.answer or {}
                print(f'{s.name:14}', {k: a[k] for k in ('error', 'failure', 'pictures', 'pictures_seen', 'frames_a_second', 'seconds', 'right_in_the_world', 'wrong_in_the_world', 'server_tick_ms', 'missed', 'repaired') if k in a} or a)
            for p in players:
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
            for p in players:
                (p.run_folder / 'cake-tempo.txt').unlink(missing_ok=True)
                if (log := p.run_folder / 'cake-tempo.log').exists():
                    print(p.number, log.read_text().splitlines()[-1])


def numbers(text: str) -> list[int]:
    return [n for part in text.split(',') for n in range(int(part.split('-')[0]), int(part.split('-')[-1]) + 1)]


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8')
    ctypes.WinDLL('user32').SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
    anyio.run(main, Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve(), int(sys.argv[3]), int(sys.argv[4]), numbers(sys.argv[5]) if len(sys.argv) > 5 else list(range(1, 26)))

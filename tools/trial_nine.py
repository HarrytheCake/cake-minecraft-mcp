"""THROWAWAY: the scenes that were missing, and the builder and the map with the real video. trial_nine.py old|lamps|cushions <folder> [scene ...]"""
import ctypes
import dataclasses
import json
import shutil
import sys
import time
from pathlib import Path

import many_games

many_games.WIDTH, many_games.HEIGHT = 384, 216
many_games.SMALL |= {'overrideWidth': 384, 'overrideHeight': 216, 'maxFps': 60, 'chatHeightUnfocused': 0.0, 'fovEffectScale': 0.0, 'fov': 0.0, 'renderClouds': 'false'}
from many_games import GB, JVM, in_place, memory_of, place, prepare, windows_of  # noqa: E402
from screen_recorder import Recorder  # noqa: E402

from cake_minecraft_mcp.launcher import Launcher  # noqa: E402
from cake_minecraft_mcp.mcp_server import HOME  # noqa: E402
from cake_minecraft_mcp.profile import load_by_name  # noqa: E402
from cake_minecraft_mcp.system import free_memory  # noqa: E402

ROOT, COPY = Path(__file__).parents[1], 70
W, H = 32, 18
KINDS = {'old': ('forge-1.12.2', '512M', 'trial-stage/stage-trial-old.jar', ['map', 'builder', 'teleport', 'container', 'trapdoors', 'sheep-face']),
         'lamps': ('kubejs-1.21.1', '768M', 'trial-stage/stage-trial-new.jar', ['lamp-day', 'bulbs-night']),
         'cushions': ('fabric-26.4.1', '900M', 'trial-cushion/cushion-trial.jar', ['cushions-mono'])}


class Scenes:
    def __init__(self, game, folder: Path, run: Path):
        self.game, self.folder, self.run = game, folder, run

    def do(self, *commands: str) -> None:
        for one in commands:
            self.game.call('command', command=one)
            time.sleep(0.15)

    def result(self, seconds: float) -> dict | str:
        found, end = self.run / 'stage-result.json', time.monotonic() + seconds
        while not found.exists():
            if time.monotonic() > end:
                return 'no result'
            time.sleep(0.2)
        time.sleep(0.3)
        return json.loads(found.read_text())

    def map(self, recorded) -> dict:
        self.do('tp @p 0.5 20 306 180 0')
        time.sleep(1.5)
        self.do('clear @p', 'fill -8 6 300 8 18 300 planks 5', 'fill -8 8 301 8 8 310 planks 1', 'fill -8 9 301 8 9 310 snow_layer 3', f'tp @p 0.5 9.375 {301.07 + 1.205} 180 0', 'stage hud off')
        time.sleep(1)
        self.game.call('map_wall', columns=3, rows=2, width=384, height=216, x=-1, y=10, z=301, file=str(self.folder / 'map/pictures.bin'))
        time.sleep(2)
        with recorded:
            return self.game._ask('map_play', dict(ticks=2, stride=1), 60)

    def wall(self, z: int, first: str, second: str) -> None:
        self.do('stage hud on', f'replaceitem entity @p slot.hotbar.0 {first}', f'replaceitem entity @p slot.hotbar.1 {second}', f'tp @p 0.5 14 {z + 15} 180 0')
        self.game.call('reach', blocks=40)
        time.sleep(1.5)
        self.do(f'fill -22 4 {z} 21 27 {z} concrete 7')
        time.sleep(1)

    def build(self, z: int, frames: list[str], ticks: int, build: int, distance: float = 11.5) -> dict:
        return self.game._ask('fast_build', dict(frames=frames, width=W, height=H, x=-16, y=6, z=z, ticks=ticks, build_ticks=build, distance=distance), 90)

    def builder(self, recorded) -> dict:
        video = Path(self.small).read_bytes()
        self.wall(0, 'concrete 64 15', 'snow 64')
        self.do('stage fov 30')
        frames = [''.join(map(str, video[n * W * H:(n + 1) * W * H])) for n in range(0, len(video) // (W * H), 2)]
        with recorded:
            r = self.build(0, frames, 4, 2, 29.4)
            self.do('stage hud off', 'stage fov 70', 'tp @p 38.5 28 58 131 14')
            time.sleep(3)
        return r

    def lamps(self, recorded) -> dict:
        self.wall(-100, 'redstone_block 64', 'redstone_lamp 64')
        with recorded:
            built = self.build(-100, ['0' * W * H, '1' * W * H], 26, 24)
            self.do('stage lamps -16 6 -98')
            time.sleep(0.5)
            self.do(f'stage play 2 {self.small}')
            r = self.result(30)
        return dict(play=r, build={k: built[k] for k in ('placed', 'missed', 'failure', 'seconds')}, found=(self.run / 'stage-built.txt').read_text())

    def lamp(self, recorded, when: str) -> dict:
        built = self.run / 'stage-built.txt'
        built.write_text('')
        self.do(f'time set {dict(day=6000, night=18000)[when]}', f'tp @p {dict(day=300, night=400)[when]}.5 -50 400.5')
        time.sleep(1.5)
        self.do('stage lamps')
        time.sleep(2.5)
        with recorded:
            self.do('stage go')
            end = time.monotonic() + 10
            while not built.read_text() and time.monotonic() < end:
                time.sleep(0.1)
            time.sleep(0.3)
            self.do(f'stage play 2 {self.small}')
            r = self.result(30)
        return dict(play=r, found=built.read_text())

    def teleport(self, recorded) -> dict:
        self.do('tp @p 0.5 60 -190 180 0')
        time.sleep(2)
        self.do(f'stage walls -16 6 -208 {self.small}')
        end = time.monotonic() + 60
        time.sleep(1)
        while 'walls' not in (self.run / 'stage-built.txt').read_text() and time.monotonic() < end:
            time.sleep(0.5)
        time.sleep(1)
        for column in (*range(9), 0):  # so that nothing has to be loaded for the first time in the show
            self.do(f'tp @p 0.5 {100 if column else 13.38} {-208 - column * 16 + 12.25} 180 0')
            time.sleep(0.4)
        time.sleep(2)
        with recorded:
            self.do(f'stage play 2 {self.small}')
            r = self.result(30)
        return dict(play=r, found=(self.run / 'stage-built.txt').read_text())

    def staged(self, recorded, build: str) -> dict | str:
        self.do('stage build' + build)
        time.sleep(2.5)
        with recorded:
            self.do(f'stage play 2 {self.small}')
            return self.result(30)

    def trapdoors(self, recorded) -> dict | str:
        self.do('tp @p 1000.5 40 400.5')
        time.sleep(1.5)
        return self.staged(recorded, ' trapdoors')

    def sheep(self, recorded, kind: str) -> dict | str:
        self.do('tp @p 1100.5 40 400.5')
        time.sleep(1.5)
        return self.staged(recorded, f' sheep-{kind}')

    def bulbs(self, recorded, when: str) -> dict | str:
        self.do('time set 18000', 'tp @p 600.5 -50 400.5')
        time.sleep(1.5)
        return self.staged(recorded, '')

    def container(self, recorded) -> dict | str:
        found = self.run / 'massive-result.json'
        found.unlink(missing_ok=True)
        self.do('massive open 32 18 12 0')
        time.sleep(1)
        with recorded:
            self.do(f'massive play 2 {self.small}')
            end = time.monotonic() + 25
            while not found.exists() and time.monotonic() < end:
                time.sleep(0.2)
            time.sleep(0.3)
        self.game.call('open_screen', close=True)
        return json.loads(found.read_text()) if found.exists() else 'no result'

    def cushions(self, recorded, kind: str) -> dict | str:
        ask = self.run / 'cushion-ask.txt'
        ask.write_text(f'build {kind}')
        time.sleep(4)
        with recorded:
            ask.write_text(f'play 2 {self.small}')
            return self.result(30)


class Recorded:
    def __init__(self, path: Path, pid: int, window: int):
        self.path, self.pid, self.window = path, pid, window

    def __enter__(self) -> None:
        self.recorder = Recorder(self.path, 384, 216, 1, 1)
        self.recorder.listen(self.pid)
        self.recorder.show(0, self.window)
        time.sleep(1.2)

    def __exit__(self, kind, *_) -> None:
        try:
            if kind is None:
                self.recorder.close()
        finally:
            self.recorder.abandon()


def main(kind: str, folder: Path, wanted: list[str]) -> None:
    ctypes.WinDLL('user32').SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
    name, heap, jar, scenes = KINDS[kind]
    profile = dataclasses.replace(load_by_name(HOME / 'profiles', name), ignore_input=True)
    prepare(name, COPY, {})
    run = HOME / 'copies' / f'{name}-{COPY}'
    (run / 'mods').mkdir(exist_ok=True)
    shutil.copy2(ROOT / jar, run / 'mods')
    print(f'free {free_memory() / GB:.1f} GB', flush=True)
    game = Launcher(ROOT / 'agent/build/libs/cake-minecraft-mcp-agent.jar', HOME).start(profile, open_world=True, jvm_args=[*JVM, f'-Xmx{heap}'], copy=COPY)
    print('ready', flush=True)
    results, found = {}, run / 'stage-result.json'
    try:
        window = windows_of(game.pid)[0]
        if not in_place(window, 1):
            place(window, 1)
        s = Scenes(game, folder, run)
        (run / 'stage-built.txt').write_text('')
        if kind != 'cushions':
            s.do('gamerule sendCommandFeedback false', 'gamerule logAdminCommands false', 'gamerule doDaylightCycle false', 'gamerule doMobSpawning false', 'weather clear', 'gamemode creative', 'time set 6000', 'difficulty peaceful')
        else:
            s.do('gamemode creative', 'time set 6000', 'weather clear', 'tp @p 0.5 -50 0.5')
            time.sleep(1.5)
        for one in wanted or scenes:
            found.unlink(missing_ok=True)
            recorded = Recorded(folder / f'{one}.mp4', game.pid, window)
            scene, _, option = one.partition('-')
            s.small = (folder / one / '32x18.bin').as_posix()
            try:
                results[one] = getattr(s, scene)(recorded, *([option] if option else []))
            except Exception as e:  # the other scenes can still be tried
                results[one] = repr(e)
            print(one, json.dumps(results[one]), f'{memory_of(game.pid):.2f} GB', flush=True)
    finally:
        (folder / f'results-{kind}-{"-".join(wanted)}.json').write_text(json.dumps(results, indent=1))
        print('closed by itself:', game.stop(), 'errors:', game.errors, flush=True)


main(sys.argv[1], Path(sys.argv[2]).resolve(), sys.argv[3:])

"""THROWAWAY: the stages of trial-stage/. trial_stage.py old|new <folder with 32x18.bin>"""
import ctypes
import dataclasses
import json
import shutil
import sys
import time
from pathlib import Path

import many_games

many_games.WIDTH, many_games.HEIGHT = 384, 216
many_games.SMALL |= {'overrideWidth': 384, 'overrideHeight': 216, 'maxFps': 60, 'chatHeightUnfocused': 0.0, 'fovEffectScale': 0.0}
from many_games import GB, JVM, in_place, memory_of, place, prepare, windows_of  # noqa: E402
from screen_recorder import Recorder  # noqa: E402

from cake_minecraft_mcp.launcher import Launcher  # noqa: E402
from cake_minecraft_mcp.mcp_server import HOME  # noqa: E402
from cake_minecraft_mcp.profile import load_by_name  # noqa: E402
from cake_minecraft_mcp.system import free_memory  # noqa: E402

COPY = 70
KINDS = {'old': ('forge-1.12.2', '320M', [('trapdoors', 'trapdoors', 6000), ('sheep-back', 'sheep-back', 6000), ('sheep-face', 'sheep-face', 6000)]),
         'new': ('kubejs-1.21.1', '768M', [('bulbs-day', '', 6000), ('bulbs-night', None, 18000)])}


def main(kind: str, folder: Path) -> None:
    ctypes.WinDLL('user32').SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
    name, heap, runs = KINDS[kind]
    profile = dataclasses.replace(load_by_name(HOME / 'profiles', name), ignore_input=True)
    prepare(name, COPY, {})
    run = HOME / 'copies' / f'{name}-{COPY}'
    (run / 'mods').mkdir(exist_ok=True)
    shutil.copy2(Path(__file__).parents[1] / f'trial-stage/stage-trial-{kind}.jar', run / 'mods')
    print(f'free {free_memory() / GB:.1f} GB', flush=True)
    launcher = Launcher(Path(__file__).parents[1] / 'agent/build/libs/cake-minecraft-mcp-agent.jar', HOME)
    begin = time.monotonic()
    game = launcher.start(profile, open_world=True, jvm_args=[*JVM, f'-Xmx{heap}'], copy=COPY)
    print(f'ready after {time.monotonic() - begin:.0f} s', flush=True)
    results, found = {}, run / 'stage-result.json'
    try:
        window = windows_of(game.pid)[0]
        if not in_place(window, 1):
            place(window, 1)

        def do(*commands: str) -> None:
            for one in commands:
                game.call('command', command=one)
                time.sleep(0.15)

        do('gamerule sendCommandFeedback false', 'gamerule doDaylightCycle false', 'gamerule doMobSpawning false', 'weather clear', 'gamemode creative')
        for n, (title, build, clock) in enumerate(runs):
            found.unlink(missing_ok=True)
            do(f'time set {clock}')
            if build is not None:
                do(f'tp @p {n * 100}.5 {"40" if kind == "old" else "-50"} 400.5')
                time.sleep(1.2)
                do(f'stage build {build}'.strip())
            time.sleep(2.5)
            recorder = Recorder(folder / f'{title}.mp4', 384, 216, 1, 1)
            try:
                recorder.listen(game.pid)
                recorder.show(0, window)
                time.sleep(1.2)
                do(f'stage play 2 {(folder / "32x18.bin").as_posix()}')
                end = time.monotonic() + 25
                while not found.exists() and time.monotonic() < end:
                    time.sleep(0.2)
                time.sleep(0.3)
                recorder.close()
            finally:
                recorder.abandon()
            results[title] = json.loads(found.read_text()) if found.exists() else 'no result'
            print(title, recorder.problem, json.dumps(results[title]), f'{memory_of(game.pid):.2f} GB', flush=True)
    finally:
        (folder / f'results-stage-{kind}.json').write_text(json.dumps(results, indent=1))
        print('closed by itself:', game.stop(), flush=True)


main(sys.argv[1], Path(sys.argv[2]).resolve())

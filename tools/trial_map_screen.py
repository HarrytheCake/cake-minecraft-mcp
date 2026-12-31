"""THROWAWAY: tries MapScreen.java in one game of 1.12.2. trial_map_screen.py <folder with pictures.bin>"""
import ctypes
import dataclasses
import json
import sys
import time
from pathlib import Path

import many_games

many_games.WIDTH, many_games.HEIGHT = 384, 216
many_games.SMALL |= {'overrideWidth': 384, 'overrideHeight': 216, 'maxFps': 60, 'chatHeightUnfocused': 0.0}
from many_games import FIRST_COPY, GB, JVM, in_place, memory_of, place, prepare, windows_of  # noqa: E402
from screen_recorder import Recorder  # noqa: E402

from cake_minecraft_mcp.launcher import Launcher  # noqa: E402
from cake_minecraft_mcp.mcp_server import HOME  # noqa: E402
from cake_minecraft_mcp.profile import load_by_name  # noqa: E402
from cake_minecraft_mcp.system import free_memory  # noqa: E402


def main(folder: Path) -> None:
    ctypes.WinDLL('user32').SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
    profile = dataclasses.replace(load_by_name(HOME / 'profiles', 'forge-1.12.2'), ignore_input=True)
    prepare('forge-1.12.2', FIRST_COPY, {})
    launcher = Launcher(Path(__file__).parents[1] / 'agent/build/libs/cake-minecraft-mcp-agent.jar', HOME)
    print(f'free {free_memory() / GB:.1f} GB', flush=True)
    game = launcher.start(profile, open_world=True, jvm_args=[*JVM, '-Xmx320M'], copy=FIRST_COPY)
    results = {}
    try:
        window = windows_of(game.pid)[0]
        if not in_place(window, 1):
            place(window, 1)

        def do(*commands: str) -> None:
            for one in commands:
                game.call('command', command=one)
                time.sleep(0.15)

        do('gamerule sendCommandFeedback false', 'gamerule logAdminCommands false', 'gamemode creative', 'gamerule doDaylightCycle false', 'gamerule doMobSpawning false',
           'time set 6000', 'weather clear', 'tp @p 0.5 20 306 180 0')
        time.sleep(1.5)
        do('clear @p', 'fill -8 6 300 8 18 300 planks 5', 'fill -8 8 301 8 8 310 planks 1', 'fill -8 9 301 8 9 310 snow_layer 3')
        near, far = 301.07 + 1.205, 301.07 + 2.3
        do(f'tp @p 0.5 9.375 {near} 180 0')
        time.sleep(1)
        print(game.call('map_wall', columns=3, rows=2, width=384, height=216, x=-1, y=10, z=301, file=str(folder / 'pictures.bin')), flush=True)
        time.sleep(2)
        results['memory_gb_before'] = memory_of(game.pid)
        for name, at, ticks, stride in (('fills-the-window-10', near, 2, 2), ('fills-the-window-20', near, 1, 1), ('from-further-back-10', far, 2, 2)):
            do(f'tp @p 0.5 9.375 {at} 180 0')
            time.sleep(0.7)
            recorder = Recorder(folder / f'{name}.mp4', 384, 216, 1, 1)
            try:
                recorder.listen(game.pid)
                recorder.show(0, window)
                time.sleep(1.2)
                results[name] = game._ask('map_play', dict(ticks=ticks, stride=stride), 60)
                recorder.close()
            finally:
                recorder.abandon()
            print(name, recorder.problem, json.dumps(results[name]), flush=True)
        results['memory_gb_after'] = memory_of(game.pid)
        results['many'] = []
        try:
            for start, end in ((2000, 2001), (2001, 2500), (2500, 3000), (3000, 3500), (3500, 4000)):
                r = game._ask('map_memory', {'from': start, 'to': end}, 60)
                r['process_gb'] = memory_of(game.pid)
                results['many'].append(r)
                print(json.dumps(r), flush=True)
                if r['used_mb'] > 285:
                    print('stopped: the heap is nearly full')
                    break
        except Exception as e:  # what we want to know
            results['many'].append(repr(e))
            print('many maps:', e, flush=True)
    finally:
        (folder / 'results.json').write_text(json.dumps(results, indent=1))
        try:
            print('closed by itself:', game.stop(), flush=True)
        except Exception as e:
            print('stop:', e, flush=True)


main(Path(sys.argv[1]).resolve())

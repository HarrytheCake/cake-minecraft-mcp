"""THROWAWAY: tries FastBuilder.java in one game of 1.12.2 and records it. server/.venv/Scripts/python.exe tools/trial_fast_builder.py <folder for the results>"""
import ctypes
import dataclasses
import json
import math
import subprocess
import sys
import time
from pathlib import Path

import many_games

many_games.WIDTH, many_games.HEIGHT = 768, 432
many_games.SMALL |= {'overrideWidth': 768, 'overrideHeight': 432, 'maxFps': 60, 'chatHeightUnfocused': 0.0}
from many_games import FIRST_COPY, GB, JVM, in_place, place, prepare, windows_of  # noqa: E402
from screen_recorder import Recorder  # noqa: E402

from cake_minecraft_mcp.launcher import Launcher  # noqa: E402
from cake_minecraft_mcp.mcp_server import HOME  # noqa: E402
from cake_minecraft_mcp.profile import load_by_name  # noqa: E402
from cake_minecraft_mcp.system import free_memory  # noqa: E402

W, H, X, Y, Z = 32, 18, -16, 6, 0


def picture(t: float) -> str:
    """A ball that circles, a bar that turns, and black and white swapped every 2.5 seconds."""
    out, swap = [], int(t / 2.5) % 2
    bx, by, turn = 16 + 9 * math.cos(t * 2.2), 9 + 4.5 * math.sin(t * 2.2), t * 1.4
    for y in range(H):
        for x in range(W):
            ball = (x + .5 - bx) ** 2 + (y + .5 - by) ** 2 < 3.6 ** 2
            u, v = (x + .5 - 16) * math.cos(turn) + (y + .5 - 9) * math.sin(turn), -(x + .5 - 16) * math.sin(turn) + (y + .5 - 9) * math.cos(turn)
            out.append(str(int((ball or abs(u) < 11 and abs(v) < 1.2) != bool(swap))))
    return ''.join(out)


def main(folder: Path) -> None:
    folder.mkdir(parents=True, exist_ok=True)
    ctypes.WinDLL('user32').SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
    profile = load_by_name(HOME / 'profiles', 'forge-1.12.2')
    if any(f.name == 'ignore_input' for f in dataclasses.fields(profile)):
        profile = dataclasses.replace(profile, ignore_input=True)
    prepare('forge-1.12.2', FIRST_COPY, {})
    launcher = Launcher(Path(__file__).parents[1] / 'agent/build/libs/cake-minecraft-mcp-agent.jar', HOME)
    print(f'free {free_memory() / GB:.1f} GB', flush=True)
    game = launcher.start(profile, open_world=True, jvm_args=[*JVM, '-Xmx512M'], copy=FIRST_COPY)
    results = {}
    try:
        print('ready', flush=True)
        window = windows_of(game.pid)[0]
        if not in_place(window, 1):
            place(window, 1)

        def do(*commands: str) -> None:
            for one in commands:
                game.call('command', command=one)
                time.sleep(0.15)

        do('gamerule sendCommandFeedback false', 'gamerule logAdminCommands false', 'gamemode creative', 'gamerule doDaylightCycle false', 'gamerule doMobSpawning false', 'time set 6000', 'weather clear', 'difficulty peaceful', 'clear @p',
           'replaceitem entity @p slot.hotbar.0 concrete 64 7', 'replaceitem entity @p slot.hotbar.1 concrete 64 0')
        results['reach'] = game.call('reach', blocks=40)
        print(results['reach'], flush=True)
        z = Z
        for name, ticks, build in (('final', 4, 2),):
            do(f'tp @p 0.5 {Y + 8} {z + 15} 180 0')
            time.sleep(1.5)
            do(f'fill {X - 6} {Y - 2} {z} {X + W + 5} {Y + H + 3} {z} concrete 7')
            time.sleep(1)
            frames = [picture(n * ticks / 20) for n in range(int(10 * 20 / ticks))]
            video = folder / (name.replace(',', '').replace(' ', '-') + '.mp4')
            recorder = Recorder(video, 768, 432, 1, 1)
            try:
                recorder.listen(game.pid)
                recorder.show(0, window)
                time.sleep(1.5)
                r = game._ask('fast_build', dict(frames=frames, width=W, height=H, x=X, y=Y, z=z, ticks=ticks, build_ticks=build, distance=11.5), 90)
                do(f'tp @p 38.5 28 {z + 58} 131 14')
                time.sleep(3)
                recorder.close()
            finally:
                recorder.abandon()
            r['video'] = recorder.problem or str(video)
            results[name] = r
            print(name, json.dumps(r, indent=1), flush=True)
            z = r['last_layer'] + 40
    finally:
        (folder / 'results.json').write_text(json.dumps(results, indent=1))
        print('closed by itself:', game.stop(), 'errors:', game.errors, flush=True)


main(Path(sys.argv[1]).resolve())

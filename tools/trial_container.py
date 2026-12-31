"""THROWAWAY: the container of trial-container/ in one game of 1.12.2. trial_container.py <folder with the .bin files>"""
import ctypes
import dataclasses
import json
import shutil
import sys
import time
from pathlib import Path

import many_games

many_games.WIDTH, many_games.HEIGHT = 384, 216
many_games.SMALL |= {'overrideWidth': 384, 'overrideHeight': 216, 'maxFps': 60, 'chatHeightUnfocused': 0.0}
from many_games import GB, JVM, in_place, memory_of, place, prepare, windows_of  # noqa: E402
from screen_recorder import Recorder  # noqa: E402

from cake_minecraft_mcp.launcher import Launcher  # noqa: E402
from cake_minecraft_mcp.mcp_server import HOME  # noqa: E402
from cake_minecraft_mcp.profile import load_by_name  # noqa: E402
from cake_minecraft_mcp.system import free_memory  # noqa: E402

COPY = 70  # a game folder of its own, because of the mod


def main(folder: Path) -> None:
    ctypes.WinDLL('user32').SetProcessDpiAwarenessContext(ctypes.c_void_p(-4))
    profile = dataclasses.replace(load_by_name(HOME / 'profiles', 'forge-1.12.2'), ignore_input=True)
    prepare('forge-1.12.2', COPY, {})
    run = HOME / 'copies' / f'forge-1.12.2-{COPY}'
    (run / 'mods').mkdir(exist_ok=True)
    shutil.copy2(Path(__file__).parents[1] / 'trial-container/massive-trial.jar', run / 'mods')
    video = (folder / '32x18.bin').read_bytes()
    size = 576
    (folder / 'flips.bin').write_bytes(b''.join(bytes(one ^ (n // 5 % 2) for one in video[n * size:(n + 1) * size]) for n in range(100)))
    launcher = Launcher(Path(__file__).parents[1] / 'agent/build/libs/cake-minecraft-mcp-agent.jar', HOME)
    print(f'free {free_memory() / GB:.1f} GB', flush=True)
    game = launcher.start(profile, open_world=True, jvm_args=[*JVM, '-Xmx320M'], copy=COPY)
    results, found = {}, run / 'massive-result.json'
    try:
        window = windows_of(game.pid)[0]
        if not in_place(window, 1):
            place(window, 1)
        for name, columns, rows, cell, palette, file in (('32x18-mix', 32, 18, 12, 0, '32x18'), ('32x18-blocks', 32, 18, 12, 1, '32x18'), ('21x12-mix', 21, 12, 18, 0, '21x12'),
                                                         ('32x18-mix-flips', 32, 18, 12, 0, 'flips')):
            found.unlink(missing_ok=True)
            game.call('command', command=f'massive open {columns} {rows} {cell} {palette}')
            time.sleep(1)
            print(game.status().get('screen'), flush=True)
            recorder = Recorder(folder / f'{name}.mp4', 384, 216, 1, 1)
            try:
                recorder.listen(game.pid)
                recorder.show(0, window)
                time.sleep(1.2)
                game.call('command', command=f'massive play 2 {(folder / (file + ".bin")).as_posix()}')
                end = time.monotonic() + 20
                while not found.exists() and time.monotonic() < end:
                    time.sleep(0.2)
                time.sleep(0.3)
                recorder.close()
            finally:
                recorder.abandon()
            results[name] = json.loads(found.read_text()) if found.exists() else 'no result'
            print(name, recorder.problem, json.dumps(results[name]), f'{memory_of(game.pid):.2f} GB', flush=True)
            game.call('open_screen', close=True)
            time.sleep(0.4)
    finally:
        (folder / 'results.json').write_text(json.dumps(results, indent=1))
        print('closed by itself:', game.stop(), flush=True)


main(Path(sys.argv[1]).resolve())

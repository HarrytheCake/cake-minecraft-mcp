"""Proves the bridge on one or two real games: python -m cake_minecraft_mcp.probe <profile.toml> [<profile.toml>] --checks status"""
import argparse
import shutil
import sys
import threading
import time
import zlib
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from pathlib import Path

from .client import BridgeError
from .launcher import GameHandle, Launcher
from .profile import Profile

SLOWEST_ANSWER_S = 1.0
GUI_SCALE = 2  # runfolder.py sets it


class CheckFailed(Exception):
    pass


@dataclass
class Run:
    """What the checks of all games share."""
    out: Path | None
    games: list[GameHandle] = field(default_factory=list)
    click: threading.Lock = field(default_factory=threading.Lock)  # one game clicks at a time, the others must not react

    def screens_of_others(self, game: GameHandle) -> dict[str, str]:
        screens = {}
        for other in self.games:
            if other is game:
                continue
            status = other.status()
            if status['state'] in ('not_running', 'not_responding', 'crashed'):
                raise CheckFailed(f'{other.game_id} is {status["state"]}, so nobody can say whether the click reached it')
            screens[other.game_id] = status['screen']
        return screens


def check_status(game: GameHandle, profile: Profile, run: Run) -> str:
    slowest = 0.0
    for _ in range(20):
        start = time.monotonic()
        status = game.status()
        slowest = max(slowest, time.monotonic() - start)
        if status['state'] != 'title':
            raise CheckFailed(f'expected the title screen, got {status}')
        time.sleep(0.1)
    if slowest > SLOWEST_ANSWER_S:
        raise CheckFailed(f'slowest answer took {slowest:.2f} s')
    return f'title screen; slowest of 20 answers {slowest * 1000:.0f} ms'


def check_click(game: GameHandle, profile: Profile, run: Run) -> str:
    with run.click:
        others = run.screens_of_others(game)
        corner = game.call('click', x=GUI_SCALE, y=GUI_SCALE)
        if corner['after']['screen'] != corner['before']['screen']:
            raise CheckFailed(f'a click in the corner changed the screen: {corner}')
        x, y = (GUI_SCALE * v for v in profile.probe_click)
        button = game.call('click', x=x, y=y)
        if button['after']['screen'] != profile.probe_screen:
            raise CheckFailed(f'expected {profile.probe_screen} after a click at {x}, {y}, got {button}')
        time.sleep(0.2)  # a click that went astray needs a moment to show
        for game_id, screen in run.screens_of_others(game).items():
            if screen != others[game_id]:
                raise CheckFailed(f'the click changed the screen of {game_id}: {others[game_id]} -> {screen}')
    alone = f'; {", ".join(others)} not affected' if others else ''
    return f'{button["before"]["screen"]} -> {button["after"]["screen"]}{alone}'


def pixels(png: Path) -> bytes:
    """The picture's unpacked data: equal pictures from the same game give equal bytes."""
    data, at, packed = png.read_bytes(), 8, b''
    while at < len(data):
        length = int.from_bytes(data[at:at + 4])
        if data[at + 4:at + 8] == b'IDAT':
            packed += data[at + 8:at + 8 + length]
        at += length + 12
    return zlib.decompress(packed)


def take_picture(game: GameHandle, out: Path | None, name: str) -> bytes:
    window, picture = game.call('window'), game.call('screenshot')
    if (picture['width'], picture['height']) != (window['width'], window['height']):
        raise CheckFailed(f'the picture is {picture["width"]}x{picture["height"]}, '
                          f'the window {window["width"]}x{window["height"]}')
    if out:
        out.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(picture['path'], out / f'{game.game_id}-{name}.png')
    return pixels(Path(picture['path']))


def check_screenshot(game: GameHandle, profile: Profile, run: Run) -> str:
    """One picture of the title screen and one after a click, so this includes the check click."""
    before = take_picture(game, run.out, '1-before')
    clicked = check_click(game, profile, run)
    if take_picture(game, run.out, '2-after') == before:
        raise CheckFailed('both pictures are the same')
    return f'two different pictures; {clicked}'


CHECKS = {'status': check_status, 'click': check_click, 'screenshot': check_screenshot}


def stop(game: GameHandle, profile: Profile) -> tuple[bool, Profile, str, str]:
    if game.status()['state'] in ('not_running', 'crashed'):
        return False, profile, 'stop', f'the game had already ended before that (exit code {game.exit_code})'
    if not game.stop():
        return False, profile, 'stop', 'had to be ended'
    if game.crashed or game.exit_code != 0:
        return False, profile, 'stop', f'closed, but with an error (exit code {game.exit_code})'
    return True, profile, 'stop', 'closed by itself'


def probe(launcher: Launcher, profiles: list[Profile], checks: list[str], out: Path | None = None) -> bool:
    passed = True

    def report(ok: bool, profile: Profile, check: str, detail: str) -> None:
        nonlocal passed
        passed &= ok
        print(f'{"PASS" if ok else "FAIL"} {profile.name} {check}: {detail}', flush=True)

    def run_checks(profile: Profile, game: GameHandle) -> None:
        for name in checks:
            try:
                detail = CHECKS[name](game, profile, run)
                if name == 'screenshot':
                    report(True, profile, 'click', 'part of screenshot')
                report(True, profile, name, detail)
            except (BridgeError, CheckFailed) as e:
                report(False, profile, name, str(e))

    run = Run(out)
    pairs: list[tuple[Profile, GameHandle]] = []
    try:
        for profile in profiles:  # one after the other, so that the second sees how much memory is left
            start = time.monotonic()
            try:
                game = launcher.start(profile)
            except BridgeError as e:
                report(False, profile, 'start', str(e))
                break
            pairs.append((profile, game))
            run.games.append(game)
            report(True, profile, 'start', f'{time.monotonic() - start:.0f} s, {game.game_id}, process {game.pid}')
        else:
            with ThreadPoolExecutor() as pool:
                list(pool.map(run_checks, *zip(*pairs)))
    finally:
        interrupted = None
        for profile, game in pairs:  # every game, whatever happens to the others
            try:
                report(*stop(game, profile))
            except Exception as e:
                report(False, profile, 'stop', str(e))
            except BaseException as e:  # Ctrl+C
                interrupted = e
        if interrupted:
            raise interrupted
    return passed


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('profiles', type=Path, nargs='+', metavar='profile', help='one or two')
    parser.add_argument('--checks', default='status', help='comma-separated: ' + ', '.join(CHECKS))
    parser.add_argument('--out', type=Path, help='folder for copies of the pictures')
    parser.add_argument('--agent', type=Path, default=Path('agent/build/libs/cake-minecraft-mcp-agent.jar'))
    parser.add_argument('--home', type=Path, default=Path.home() / '.cake-minecraft-mcp')
    parser.add_argument('--stop-limit', type=float, default=20)
    args = parser.parse_args(argv)
    checks = args.checks.split(',')
    if unknown := set(checks) - set(CHECKS):
        parser.error(f'unknown check {sorted(unknown)[0]}')
    if len(args.profiles) > 2:
        parser.error('at most two games')
    if 'screenshot' in checks:  # it contains the click check, which needs the title screen
        checks = [c for c in checks if c != 'click']
    sys.stdout.reconfigure(errors='replace')  # a crash report may hold letters this console can't show
    launcher = Launcher(args.agent, args.home, stop_limit_s=args.stop_limit)
    try:
        return 0 if probe(launcher, [Profile.load(p) for p in args.profiles], checks, args.out) else 1
    except BridgeError as e:
        print(f'FAIL {e}')
        return 1


if __name__ == '__main__':
    sys.exit(main())

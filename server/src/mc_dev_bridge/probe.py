"""Proves the bridge on real games: python -m mc_dev_bridge.probe <profile.toml> --checks status"""
import argparse
import shutil
import sys
import time
import zlib
from pathlib import Path

from .client import BridgeError
from .launcher import GameHandle, Launcher
from .profile import Profile

SLOWEST_ANSWER_S = 1.0
GUI_SCALE = 2  # runfolder.py sets it


class CheckFailed(Exception):
    pass


def check_status(game: GameHandle, profile: Profile, out: Path | None) -> str:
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


def check_click(game: GameHandle, profile: Profile, out: Path | None) -> str:
    corner = game.call('click', x=GUI_SCALE, y=GUI_SCALE)
    if corner['after']['screen'] != corner['before']['screen']:
        raise CheckFailed(f'a click in the corner changed the screen: {corner}')
    x, y = (GUI_SCALE * v for v in profile.probe_click)
    button = game.call('click', x=x, y=y)
    if button['after']['screen'] != profile.probe_screen:
        raise CheckFailed(f'expected {profile.probe_screen} after a click at {x}, {y}, got {button}')
    return f'{button["before"]["screen"]} -> {button["after"]["screen"]}'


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


def check_screenshot(game: GameHandle, profile: Profile, out: Path | None) -> str:
    """One picture of the title screen and one after a click, so this includes the check click."""
    before = take_picture(game, out, '1-before')
    clicked = check_click(game, profile, out)
    if take_picture(game, out, '2-after') == before:
        raise CheckFailed('both pictures are the same')
    return f'two different pictures; {clicked}'


CHECKS = {'status': check_status, 'click': check_click, 'screenshot': check_screenshot}


def probe(launcher: Launcher, profile: Profile, checks: list[str], out: Path | None = None) -> bool:
    passed = True

    def report(ok: bool, check: str, detail: str) -> None:
        nonlocal passed
        passed &= ok
        print(f'{"PASS" if ok else "FAIL"} {profile.name} {check}: {detail}', flush=True)

    start = time.monotonic()
    try:
        game = launcher.start(profile)
    except BridgeError as e:
        report(False, 'start', str(e))
        return False
    report(True, 'start', f'{time.monotonic() - start:.0f} s, {game.game_id}, process {game.pid}')
    try:
        for name in checks:
            try:
                detail = CHECKS[name](game, profile, out)
                if name == 'screenshot' and 'click' not in checks:
                    report(True, 'click', 'part of screenshot')
                report(True, name, detail)
            except (BridgeError, CheckFailed) as e:
                report(False, name, str(e))
    finally:
        by_itself = game.stop()
        report(by_itself, 'stop', 'closed by itself' if by_itself else 'had to be ended')
    return passed


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('profile', type=Path)
    parser.add_argument('--checks', default='status', help='comma-separated: ' + ', '.join(CHECKS))
    parser.add_argument('--out', type=Path, help='folder for copies of the pictures')
    parser.add_argument('--agent', type=Path, default=Path('agent/build/libs/mc-dev-bridge-agent.jar'))
    parser.add_argument('--home', type=Path, default=Path.home() / '.mc-dev-bridge')
    parser.add_argument('--stop-limit', type=float, default=20)
    args = parser.parse_args(argv)
    checks = args.checks.split(',')
    if unknown := set(checks) - set(CHECKS):
        parser.error(f'unknown check {sorted(unknown)[0]}')
    if 'screenshot' in checks:  # it contains the click check, which needs the title screen
        checks = [c for c in checks if c != 'click']
    launcher = Launcher(args.agent, args.home, stop_limit_s=args.stop_limit)
    try:
        return 0 if probe(launcher, Profile.load(args.profile), checks, args.out) else 1
    except BridgeError as e:
        print(f'FAIL {args.profile.stem}: {e}')
        return 1


if __name__ == '__main__':
    sys.exit(main())

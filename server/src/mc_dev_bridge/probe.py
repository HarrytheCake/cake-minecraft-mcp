"""Proves the bridge on real games: python -m mc_dev_bridge.probe <profile.toml> --checks status"""
import argparse
import sys
import time
from pathlib import Path

from .client import BridgeError
from .launcher import GameHandle, Launcher
from .profile import Profile

SLOWEST_ANSWER_S = 1.0
GUI_SCALE = 2  # runfolder.py sets it


class CheckFailed(Exception):
    pass


def check_status(game: GameHandle, profile: Profile) -> str:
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


def check_click(game: GameHandle, profile: Profile) -> str:
    corner = game.call('click', x=GUI_SCALE, y=GUI_SCALE)
    if corner['after']['screen'] != corner['before']['screen']:
        raise CheckFailed(f'a click in the corner changed the screen: {corner}')
    x, y = (GUI_SCALE * v for v in profile.probe_click)
    button = game.call('click', x=x, y=y)
    if button['after']['screen'] != profile.probe_screen:
        raise CheckFailed(f'expected {profile.probe_screen} after a click at {x}, {y}, got {button}')
    return f'{button["before"]["screen"]} -> {button["after"]["screen"]}'


CHECKS = {'status': check_status, 'click': check_click}


def probe(launcher: Launcher, profile: Profile, checks: list[str]) -> bool:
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
                report(True, name, CHECKS[name](game, profile))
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
    parser.add_argument('--agent', type=Path, default=Path('agent/build/libs/mc-dev-bridge-agent.jar'))
    parser.add_argument('--home', type=Path, default=Path.home() / '.mc-dev-bridge')
    parser.add_argument('--stop-limit', type=float, default=20)
    args = parser.parse_args(argv)
    checks = args.checks.split(',')
    if unknown := set(checks) - set(CHECKS):
        parser.error(f'unknown check {sorted(unknown)[0]}')
    launcher = Launcher(args.agent, args.home, stop_limit_s=args.stop_limit)
    try:
        return 0 if probe(launcher, Profile.load(args.profile), checks) else 1
    except BridgeError as e:
        print(f'FAIL {args.profile.stem}: {e}')
        return 1


if __name__ == '__main__':
    sys.exit(main())

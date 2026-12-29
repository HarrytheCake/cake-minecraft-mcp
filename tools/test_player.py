"""The parts of show.py that need no game."""
import random
from types import SimpleNamespace

import pytest
from player import ACTIVITIES, Player, Program, aim, on_ground


def test_no_two_games_do_the_same_at_once_and_each_does_everything():
    program, players = Program(), [SimpleNamespace(done={}, random=random.Random(n)) for n in range(16)]
    now, order = {}, random.Random(1)
    for n in range(16):
        now[n] = program.next(players[n])
    for _ in range(16 * 400):
        n = order.randrange(16)
        program.running.discard(now[n])
        now[n] = program.next(players[n])
        assert len(set(now.values())) == 16 and program.running == set(now.values())
    assert all(set(one.done) == set(ACTIVITIES) for one in players)


def test_every_activity_exists():
    assert len(ACTIVITIES) == len(set(ACTIVITIES)) >= 17
    assert all(callable(getattr(Player, name)) for name in ACTIVITIES)


@pytest.mark.parametrize('point, look', [((0.5, 1.62, 3), [0, 0]), ((-3, 1.62, 0.5), [90, 0]), ((3, 1.62, 0.5), [-90, 0]), ((0.5, 0, 2.12), [0, 45])])
def test_aim(point, look):
    assert aim(*point) == pytest.approx(look, abs=0.01)


def test_on_ground():
    assert on_ground(0, 3, 'key.use') == {'look': aim(0.5, 0, 3.5), 'keys': ['key.use']}

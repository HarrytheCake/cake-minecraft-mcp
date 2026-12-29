"""How the games of show.py play a song, without any game."""
from types import SimpleNamespace

import anyio
from orchestra import Orchestra
from song import Clock, Song


def test_a_long_song_keeps_to_what_mc_play_takes():
    """A step may be at most 90 s after its start time."""
    hits, played = [(n * 0.5, 5) for n in range(300)], []

    async def play(steps, start):
        played.extend((start + step['at'], step['at']) for step in steps)
        return 0
    m = SimpleNamespace(part='door', clock=Clock(0.1, None), step=lambda note: {'keys': ['key.use']}, player=SimpleNamespace(play=play, number=1))
    anyio.run(Orchestra([], Song('t', 'b', 150, {'door': hits}), None)._play, m, 1000.0)
    assert len(played) == 300 and all(0 <= at <= 20 for _, at in played)
    assert all(abs(moment - (1000 + at - 0.05 - 0.1)) < 0.001 for (moment, _), (at, _) in zip(played, hits, strict=True))  # a door is 50 ms early

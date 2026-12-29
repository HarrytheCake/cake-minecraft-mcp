"""The parts of the show's music that need no game."""
import json
import math
import random
from pathlib import Path

import pytest
import song
from song import Clock, best_start, hear_tests, load, onset, phrases, seats


def written(tmp_path, *sections):
    path = tmp_path / 'song.json'
    path.write_text(json.dumps({'title': 't', 'by': 'b', 'sections': sections}))
    return path


def test_a_song_becomes_moments(tmp_path):
    made = load(written(tmp_path, {'step': 0.25, 'parts': {'harp': '3 . 5 .', 'piston': 'x .'}}, {'step': 0.125, 'times': 2, 'parts': {'harp': ['7 .', '. 8']}}))
    assert made.parts['harp'] == [(0, 3), (0.5, 5), (1, 7), (1.375, 8), (1.5, 7), (1.875, 8)]
    assert made.parts['piston'] == [(0, None), (0.5, None)] and made.seconds == 2


@pytest.mark.parametrize('parts, word', [({'harp': '1 2 3', 'piston': 'x .'}, 'piston'), ({'harp': '25'}, '25'), ({'piston': '3'}, 'piston'), ({'harp': 'x'}, 'harp'), ({'horn': 'x'}, 'horn')])
def test_a_wrong_song_is_refused(tmp_path, parts, word):
    with pytest.raises(ValueError, match=word):
        load(written(tmp_path, {'step': 0.25, 'parts': parts}))


@pytest.mark.parametrize('path', sorted(Path(__file__).with_name('songs').glob('*.json')), ids=lambda path: path.stem)
def test_our_songs(path):
    made = load(path)
    assert 40 <= made.seconds <= 62
    for name, hits in made.parts.items():
        assert len({note for _, note in hits}) <= song.PLACES and len(hits) <= 480, name


def test_hears_where_a_sound_begins():
    quiet, noise = [3] * 40, random.Random(1)
    rings = [int(9000 * math.exp(-n / 60)) + noise.randrange(50) for n in range(300)]
    assert onset(quiet + rings, 0, 200) == pytest.approx(40, abs=1)
    before = [int(4000 * math.exp(-n / 100)) for n in range(120)]  # the end of another sound
    assert onset(before + rings, 0, 300) == pytest.approx(120, abs=1)
    assert onset(quiet * 5, 0, 200) is None


def test_a_button_that_comes_out_again_is_no_press():
    for delay in (0.09, 0.21, 0.35):
        loud, presses = [2] * 9000, [heard(at, 0.01, delay) for at in song.TESTS]
        for begin, peak in [(one, 1700) for one in presses] + [(one + 1, 2600) for one in presses]:
            for n in range(80):
                loud[int(begin * 1000) + n] = max(loud[int(begin * 1000) + n], int(peak * math.exp(-n / 20)))
        assert hear_tests(loud) == pytest.approx(presses, abs=0.003)
    assert hear_tests([2] * 9000) == [None] * 12


def heard(at, phase, delay, late=lambda: 0):
    """A game that only does things 20 times a second."""
    return math.ceil((at + delay - phase) / 0.05) * 0.05 + phase + late()


def test_a_clock_finds_the_ticks_of_a_game():
    chance = random.Random(5)
    for phase, delay in ((0.013, 0.08), (0.049, 0.121), (0.0, 0.05)):
        tests = [100 + at for at in song.TESTS]
        clock = Clock.of(tests, [heard(at, phase, delay, lambda: chance.uniform(0, 0.012)) for at in tests])
        for _ in range(50):
            wanted = 200 + chance.uniform(0, 60)
            off, at = clock.plan(wanted)
            assert abs(off) <= 0.0251
            assert heard(at, phase, delay) == pytest.approx(wanted + off, abs=0.012)


def test_a_clock_without_ticks():
    tests = [100 + at for at in song.TESTS]
    clock = Clock.of(tests, [at + 0.042 for at in tests])
    assert clock.plan(207.777) == pytest.approx((0, 207.735))


def test_a_clock_leaves_out_what_it_did_not_hear():
    tests = [100 + at for at in song.TESTS]
    onsets = [heard(at, 0.02, 0.08) for at in tests]
    onsets[3], onsets[5] = None, onsets[5] + 0.12
    assert Clock.of(tests, onsets).plan(200.02)[0] == pytest.approx(0, abs=0.003)
    assert Clock.of(tests, [None] * 9 + onsets[9:]) is None


def test_a_clock_is_corrected():
    clock = Clock(0.15, 0.02)
    clock.correct(0.052)  # a tick later than before, and all ticks 2 ms later
    assert (clock.delay, clock.phase) == pytest.approx((0.202, 0.022))
    clock.correct(-0.03)
    assert (clock.delay, clock.phase) == pytest.approx((0.172, 0.042))
    free = Clock(0.15, None)
    free.correct(0.03)
    assert (free.delay, free.phase) == (pytest.approx(0.18), None)


def test_phrases_end_where_a_pause_is():
    hits = [(round(n * 0.2, 1), n) for n in range(100) if n % 16 != 13]
    found = phrases(hits, 6)
    assert [hit for one in found for hit in one] == hits and 3 <= len(found) <= 4
    assert all(after[0][0] - before[-1][0] > 0.3 for before, after in zip(found, found[1:]))
    assert phrases([(1.0, 2)], 6) == [[(1.0, 2)]]


def test_a_long_pause_does_not_make_the_rest_one_phrase():
    hits = [(n * 0.5, None) for n in range(4)] + [(20 + n * 0.5, None) for n in range(60)]
    found = phrases(hits, 6)
    assert found[0] == hits[:4] and [hit for one in found for hit in one] == hits
    assert all(one[-1][0] - one[0][0] <= 9 for one in found)
    for hits in load(Path(__file__).with_name('songs') / 'mountain-king.json').parts.values():
        assert all(one[-1][0] - one[0][0] <= 9 for one in phrases(hits, 6))


def test_the_tune_goes_to_games_that_tick_together():
    parts = ['harp', 'flute', 'bass', 'door', 'gate', 'click']
    clocks = [Clock(0.1, one) for one in (0.030, 0.012, 0.049, 0.001, 0.046)] + [None]
    assert seats(parts, ('bass', 'click'), clocks) == ['gate', 'door', 'bass', 'flute', 'harp', 'click']
    assert seats(parts, ('bass', 'click'), [None] * 6) == parts
    assert seats(['door', 'harp'], ('bass', 'click'), clocks[:2]) == ['harp', 'door']


def test_starts_when_it_suits_the_games_and_the_melody_most():
    hits = [(n * 0.25, None) for n in range(8)]
    melody = [(at, 5) for at, _ in hits]
    start = best_start(100, [(melody, Clock(0.1, 0.02)), (hits, Clock(0.1, 0.03))])
    assert 100 <= start < 100.05 and start % 0.05 == pytest.approx(0.0225, abs=0.0016)

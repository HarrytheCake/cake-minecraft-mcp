"""The music of show.py without any game: what a song file says, when a sound begins, and how a game's own clock is used.

A song is a JSON file with `title`, `by` and `sections`. A section has `step` (seconds), `parts` and maybe `times`. A part is a text, or a
list of texts, with one word for each step: `.` for nothing, `x` for a hit, or for the parts with note blocks a note from 0 (F sharp) to
24, two octaves higher. The longest part gives the section its length; shorter ones are repeated.
"""
from __future__ import annotations

import json
import math
import os
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path
from statistics import mean, median

NOTES = ('harp', 'flute', 'bell', 'xylophone', 'bass', 'chord1', 'chord2', 'kick', 'snare', 'hat')
SOUNDS = ('piston', 'door', 'gate', 'button', 'stone', 'glass', 'snowball', 'click', 'rocket')
PLACES = 14  # note blocks within reach of a player
TICK = 1 / float(os.environ.get('CAKE_TICKS_A_SECOND', 20))  # trial
TESTS = [n * 0.6 + (n * 5 % 12) * TICK / 12 for n in range(12)]  # seconds; together they meet a tick at every part of it. A button clicks again after 1 s
WAIT = 0.45  # no sound comes later than this
SEEN = 0.02  # a sound within this of the others' time is no mistake


@dataclass
class Song:
    title: str
    by: str
    seconds: float
    parts: dict[str, list[tuple[float, int | None]]]


def load(path: Path) -> Song:
    given, begin, parts = json.loads(path.read_text(encoding='utf-8')), 0.0, {}
    for section in given['sections']:
        words = {name: (one if isinstance(one, str) else ' '.join(one)).split() for name, one in section['parts'].items()}
        length = max(map(len, words.values()))
        for name, line in words.items():
            if length % len(line):
                raise ValueError(f'{name} has {len(line)} steps, which does not fit into {length}')
            hits = [(n, _note(name, line[n % len(line)])) for n in range(length) if line[n % len(line)] != '.']
            for again in range(section.get('times', 1)):
                parts.setdefault(name, []).extend((round(begin + (again * length + n) * section['step'], 4), note) for n, note in hits)
        begin += length * section['step'] * section.get('times', 1)
    return Song(given['title'], given['by'], begin, parts)


def _note(part: str, word: str) -> int | None:
    if part in SOUNDS and word == 'x':
        return None
    if part in NOTES and word.isdigit() and int(word) <= 24:
        return int(word)
    raise ValueError(f'{part}: {word}')


def onset(loud: Sequence[int], begin: int, end: int) -> int | None:
    """Where the sound with the steepest rise begins. `loud` has the peak of each millisecond."""
    best, found = 300, None
    for at in range(max(begin, 1), min(end, len(loud) - 1)):
        before = max(loud[max(0, at - 12):at])
        rise = max(loud[at:at + 8]) - before
        if rise > best * 1.02:
            best, found = rise, at
    if found is None:
        return None
    before = max(loud[max(0, found - 12):found])
    while loud[found] < before + best * 0.3:
        found += 1
    return found


def hear_tests(loud: Sequence[int]) -> list[float | None]:
    """When the sounds of TESTS began. `loud` begins with the first test. Only the first two can't be mistaken for another sound of the same thing,
    such as a button that comes out again, so they tell where to listen for the others."""
    def between(low: float, high: float) -> list[float | None]:
        return [None if (found := onset(loud, int((at + low) * 1000), int((at + high) * 1000))) is None else found / 1000 for at in TESTS]
    first = [one - at for one, at in zip(between(0, WAIT)[:2], TESTS, strict=False) if one is not None]
    if len(first) < 2 or abs(first[0] - first[1]) > TICK + SEEN:
        return [None] * len(TESTS)
    return between(max(0, mean(first) - TICK - SEEN), mean(first) + TICK + SEEN)


@dataclass
class Clock:
    """`delay`: from the moment of a step to its sound, on the average. `phase`: when the ticks are, or None if it doesn't wait for them."""
    delay: float
    phase: float | None

    @classmethod
    def of(cls, steps: list[float], onsets: list[float | None]) -> Clock | None:
        delays = [(step, heard - step) for step, heard in zip(steps, onsets, strict=True) if heard is not None]
        if len(delays) < 6:
            return None
        middle = median(one for _, one in delays)
        delays = [(step, one) for step, one in delays if abs(one - middle) < TICK / 2 + SEEN]
        if len(delays) < 6:
            return None
        delay = mean(one for _, one in delays)
        if max(abs(one - delay) for _, one in delays) < 0.012:
            return cls(delay, None)
        angles = [(step + one) % TICK * math.tau / TICK for step, one in delays]
        turn = math.atan2(mean(map(math.sin, angles)), mean(map(math.cos, angles)))
        return cls(delay, turn % math.tau * TICK / math.tau)

    def plan(self, wanted: float) -> tuple[float, float]:
        """How far the nearest possible sound is from the wanted moment, and the moment of the step for it."""
        heard = wanted if self.phase is None else round((wanted - self.phase) / TICK) * TICK + self.phase
        return heard - wanted, heard - self.delay


    def correct(self, late: float) -> None:
        """The sounds came so much later than planned. Whole ticks are only a longer way; the rest means that the ticks have moved."""
        self.delay += late
        if self.phase is not None:
            self.phase = (self.phase + late) % TICK


def phrases(hits: list[tuple[float, int | None]], seconds: float) -> list[list[tuple[float, int | None]]]:
    """Pieces of about that length, cut at the longest pauses."""
    found, begin = [], 0
    while hits[-1][0] - hits[begin][0] > seconds * 1.5:
        near = [n for n in range(begin + 1, len(hits)) if abs(hits[n][0] - hits[begin][0] - seconds) < 1.5]
        if near:
            end = max(near, key=lambda n: round(hits[n][0] - hits[n - 1][0], 3))
        else:  # a long pause: it ends there
            end = next(n for n in range(begin + 1, len(hits)) if hits[n][0] - hits[begin][0] > seconds)
        found.append(hits[begin:end])
        begin = end
    return [*found, hits[begin:]]


def seats(parts: Sequence[str], fixed: Sequence[str], clocks: Sequence[Clock | None]) -> list[str]:
    """Who plays what. The fixed parts stay at their places. The other parts with notes go to the games whose ticks are nearest to those of the
    first fixed one, for a tune is hard to hear when its instruments are apart."""
    def apart(n: int) -> float:
        if not clocks[n] or clocks[n].phase is None or not clocks[first] or clocks[first].phase is None:
            return TICK
        return abs((clocks[n].phase - clocks[first].phase + TICK / 2) % TICK - TICK / 2)

    first = parts.index(fixed[0]) if fixed[0] in parts else 0
    free = sorted((n for n, part in enumerate(parts) if part not in fixed), key=apart)
    found = list(parts)
    for n, part in zip(free, sorted((parts[n] for n in free), key=lambda part: part not in NOTES), strict=True):
        found[n] = part
    return found


def best_start(earliest: float, parts: list[tuple[list[tuple[float, int | None]], Clock]]) -> float:
    """The moment within one tick at which the games are least far from the song. Each part has its hits and its game's clock. Notes count more."""
    def wrong(start: float) -> float:
        return sum((3 if note is not None else 1) * clock.plan(start + at)[0] ** 2 for hits, clock in parts for at, note in hits[:64])
    return min((earliest + n * TICK / 25 for n in range(25)), key=wrong)

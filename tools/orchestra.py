"""All games of show.py play one piece of music together. Every sound is something that a player does in a game.

Each game has one part: note blocks, a piston, doors, buttons, blocks placed or broken, snowballs, clicks in a menu, rockets. First each
one tunes up: it plays some sounds at known moments, and the recording of this one game tells how long they take and when its 20 ticks
a second are. With that, mc_play does each step just so early that its sound comes at the right moment.
"""
from __future__ import annotations

import time
from collections.abc import Awaitable, Callable
from statistics import median

import anyio
from many_games import guarded
from player import SWITCH, Player, Step, aim, on_ground
from screen_recorder import Recorder
from song import NOTES, TESTS, WAIT, Clock, Song, best_start, hear_tests, onset, phrases, seats

# One part for each game. Bass and click are played by the games at these places; the other parts are given out in take_seats
PARTS = ('harp', 'flute', 'bell', 'xylophone', 'bass', 'chord1', 'chord2', 'piston', 'door', 'gate', 'button', 'stone', 'glass', 'snowball', 'click', 'rocket')
# These two would be too loud, so their games are less loud than the others and always the same ones
FIXED = {'bass': {'soundCategory_master': 0.28}, 'click': {'soundCategory_master': 0.15}}
VOLUME = {'soundCategory_master': 0.5, 'soundCategory_record': 1.0, 'soundCategory_block': 0.55, 'soundCategory_neutral': 0.7, 'soundCategory_player': 0.7, 'soundCategory_ambient': 0.7}
# The block below makes the instrument: its name now, in 1.12, and what the note block calls it
BELOW = {'harp': ('dirt', 'dirt', 'harp'), 'flute': ('clay', 'clay', 'flute'), 'bell': ('gold_block', 'gold_block', 'bell'),
         'xylophone': ('bone_block', 'bone_block', 'xylophone'), 'bass': ('oak_planks', 'planks', 'bass'),
         'chord1': ('white_wool', 'wool', 'guitar'), 'chord2': ('white_wool', 'wool', 'guitar')}
PHRASE = 6  # seconds until a game corrects itself
STANDS = [(x, 0, 2) for x in range(-3, 4)] + [(x, 1, 3) for x in range(-3, 4)]  # two rows, the second one behind and higher
# The sounds of doors and pistons begin slowly and differ each time. So these games tune up with something clear that takes the same way through the game
TUNES_WITH = {'door': 'gate', 'piston': 'lever'}
EARLY = {'door': 0.05, 'piston': 0.1}  # until they are loud
PANES = [(x, y, z) for z in (2, 3, 4) for y in range(4) for x in range(-3, 4) if z < 4 or abs(x) < 3]


class Musician:
    def __init__(self, player: Player, part: str, notes: list[int]):
        self.player, self.part, self.notes, self.done, self.switches = player, part, notes, 0, []
        self.uses = TUNES_WITH.get(part, part)
        self.clock: Clock | None = None
        self.off: list[float] = []

    async def get_ready(self) -> None:
        p, y = self.player, self.player.y
        await p.area()
        await p.quick('gamemode creative', 'difficulty peaceful', 'effect @p resistance 600 9 true' if p.old else 'effect give @p resistance 600 9 true')
        if self.part in NOTES:
            now, old, instrument = BELOW[self.part]
            commands = []
            for note, (x, up, z) in zip(self.notes, STANDS, strict=False):
                commands += [f'setblock {x} {y + up - 1} {z} {old if p.old else now}',
                             f'setblock {x} {y + up} {z} ' + (f'noteblock 0 replace {{note:{note}b}}' if p.old else f'note_block[note={note},instrument={instrument}]')]
            await p.quick(*commands, 'clear @p', 'gamemode survival')  # in creative a hit would break the block
            p.holds_now = ()
        else:
            await getattr(self, f'_ready_{self.uses}')(p, y)

    async def _ready_lever(self, p: Player, y: int) -> None:
        await p.quick(f'setblock 0 {y} 2 {p.name("lever[face=floor]")}')

    async def _ready_piston(self, p: Player, _y: int) -> None:
        await p.piston_machine()

    async def _ready_door(self, p: Player, y: int) -> None:
        low, high = ('wooden_door 1', 'wooden_door 8') if p.old else (f'oak_door[facing=south,hinge=left,half={one}]' for one in ('lower', 'upper'))
        await p.quick(*(f'setblock {x} {y + up} 2 {half}' for x in range(-2, 3) for up, half in ((0, low), (1, high))))

    async def _ready_gate(self, p: Player, y: int) -> None:
        await p.quick(f'fill -2 {y} 3 2 {y} 3 {p.item("oak_fence_gate")}')

    async def _ready_button(self, p: Player, y: int) -> None:
        await p.quick(f'fill -3 {y} 3 3 {y + 2} 3 stone', f'fill -3 {y + 1} 2 3 {y + 2} 2 ' + ('stone_button 4' if p.old else 'stone_button[face=wall,facing=north]'))

    async def _ready_stone(self, p: Player, _y: int) -> None:
        await p.hold(*p.blocks)

    async def _ready_glass(self, p: Player, y: int) -> None:
        await p.quick(f'fill -3 {y} 2 3 {y + 3} 3 glass', f'fill -2 {y} 4 2 {y + 3} 4 glass')

    async def _ready_snowball(self, p: Player, _y: int) -> None:
        await p.hold('snowball')

    async def _ready_rocket(self, p: Player, _y: int) -> None:
        await p.hold('firework_rocket')

    async def _ready_click(self, p: Player, _y: int) -> None:
        self.switches = await p.open_switches()

    async def again(self) -> None:
        """After the tuning: what it used up, or what this game really plays with."""
        if self.part == 'glass' or self.uses != self.part:
            self.done, self.uses = 0, self.part
            await self.get_ready()

    def step(self, note: int | None) -> Step:
        n, self.done, p = self.done, self.done + 1, self.player
        if self.part in NOTES:
            x, up, z = STANDS[self.notes.index(self.notes[n % len(self.notes)] if note is None else note)]
            return {'look': aim(x + 0.5, up + 0.6, z), 'keys': ['key.attack']}
        match self.uses:
            case 'piston' | 'lever':
                return {'look': aim(0.5, 0.2, 2.5), 'keys': ['key.use']}
            case 'door':  # the edge with the hinge is at the same place, open or closed
                return {'look': aim(n * 2 % 5 - 2 + 0.906, 0.8, 2.094), 'keys': ['key.use']}
            case 'gate':
                return {'look': aim(n * 2 % 5 - 2 + 0.5, 0.6, 3.5), 'keys': ['key.use']}
            case 'button':  # each one needs a second until it can be pressed again
                return {'look': aim(n * 3 % 7 - 3 + 0.5, 1.5 + n // 7 % 2, 2.95), 'keys': ['key.use']}
            case 'stone':  # one down, and away again
                return on_ground((n // 2 * 2) % 5 - 2, 3, *(('key.attack',) if n % 2 else (f'key.hotbar.{n // 2 % 5 + 1}', 'key.use')))
            case 'glass':
                x, up, z = PANES[n % len(PANES)]
                return {'look': aim(x + 0.5, up + 0.5, z), 'keys': ['key.attack']}
            case 'click':
                return {'clicks': [{'target': p.random.choice(self.switches)}]}
            case 'snowball':
                return {'look': [(n * 25) % 120 - 60, -20 - n % 3 * 10], 'keys': ['key.hotbar.1', 'key.use']}
        return on_ground(n % 5 - 2, 4, 'key.hotbar.1', 'key.use')  # a rocket


class Orchestra:
    def __init__(self, players: list[Player], song: Song, recorder: Recorder, parts: tuple[str, ...] = PARTS):
        self.song, self.recorder = song, recorder
        self.players, self.parts = sorted(players, key=lambda p: p.number), parts
        self.musicians: list[Musician] = []
        self.latest, self.corrected = 0, 0

    async def take_seats(self) -> None:
        """All play one note first, except for the game that stays in its menu. That tells which games tick at nearly the same time."""
        seated = list(zip(self.players, self.parts, strict=False))
        first = {p.number: Musician(p, 'harp', [12]) for p, part in seated if part != 'click'}
        self.musicians = list(first.values())
        for m in self.musicians:
            m.player.now = 'one note together'
        await self._all(Musician.get_ready)
        await self.tune(self.musicians)
        found = seats([part for _, part in seated], tuple(FIXED), [first[p.number].clock if p.number in first else None for p, _ in seated])
        self.musicians = [Musician(p, part, sorted({note for _, note in self.song.parts[part]} - {None})) for (p, _), part in zip(seated, found, strict=True) if self.song.parts.get(part)]

    async def _all(self, work: Callable[[Musician], Awaitable[None]]) -> None:
        async def one(_player: Player, m: Musician) -> None:
            await work(m)

        async with anyio.create_task_group() as group:
            for m in self.musicians:
                group.start_soon(guarded, m.player, one, m)

    async def perform(self) -> None:
        await self.take_seats()
        for m in self.musicians:
            m.player.now = f'part {m.part}'
        await self._all(Musician.get_ready)
        await self.tune(self.musicians)
        if again := [m for m in self.musicians if not m.clock]:
            await self.tune(again)
        for m in self.musicians:
            m.player.check('tunes up', m.clock is not None)
            m.clock = m.clock or Clock(0.1, None)
        await self._all(Musician.again)
        start = best_start(time.time() + 3, [(self.song.parts[m.part], m.clock) for m in self.musicians])
        await self._all(lambda m: self._play(m, start))
        await self._all(self._finale)
        await anyio.sleep(3)
        self._listen_back(start)

    async def tune(self, musicians: list[Musician]) -> None:
        start = time.time() + 1.5

        async def one(m: Musician) -> None:
            if m in musicians:
                await m.player.play([{'at': at, **m.step(None)} for at in TESTS], start)

        await self._all(one)
        await anyio.sleep(WAIT + 0.2)
        begin = self.recorder.at(start)
        for m in musicians:
            loud = self.recorder.loudness(m.player.pid, begin, begin + TESTS[-1] + WAIT + 0.1)
            found = hear_tests(loud)
            m.clock = Clock.of([start + at for at in TESTS], [None if one is None else start + one for one in found])
            print(f'game {m.player.number:2} {m.part:8} ' + (f'its sounds take {m.clock.delay * 1000:3.0f} ms; ticks at {"any time" if m.clock.phase is None else f"{m.clock.phase * 1000:.0f} ms"}'
                                                             if m.clock else f'not heard well: {found}, loudest {max(loud, default=0)}'), flush=True)

    async def _play(self, m: Musician, start: float) -> None:
        early = EARLY.get(m.part, 0)
        for hits in phrases(self.song.parts[m.part], PHRASE):
            plan = [m.clock.plan(start + at - early) for at, _ in hits]
            begin = plan[0][1]  # not the song's: a step can't be more than 90 s after it
            steps = [{'at': round(step - begin, 4), **m.step(note)} for (_, step), (_, note) in zip(plan, hits, strict=True)]
            async with anyio.create_task_group() as both:
                if not early:
                    both.start_soon(self._correct, m, [start + at + off for (at, _), (off, _) in zip(hits, plan, strict=True)])
                self.latest = max(self.latest, await m.player.play(steps, begin))
                both.cancel_scope.cancel()

    async def _correct(self, m: Musician, planned: list[float]) -> None:
        """Like a musician: listens to itself, and plays the next phrase earlier or later."""
        await anyio.sleep(max(0, planned[-1] - m.clock.delay - 0.4 - time.time()))
        planned = [one for one in planned if one < time.time() - 0.15]
        if len(planned) < 4:
            return
        begin = planned[0] - 0.2
        loud = self.recorder.loudness(m.player.pid, self.recorder.at(begin), self.recorder.at(time.time()))
        late = [found / 1000 + begin - one for one in planned if (found := onset(loud, int((one - begin) * 1000) - 60, int((one - begin) * 1000) + 60)) is not None]
        if len(late) >= 4 and abs(median(late)) > 0.01:
            m.clock.correct(median(late))
            self.corrected += 1

    async def _finale(self, m: Musician) -> None:
        if m.part != 'click':  # its world stands still behind the menu
            y = m.player.y
            await m.player.call('command', command=f'summon {"tnt" if m.player.old else "minecraft:tnt"} 0 {y} 5' + ('' if m.player.old else ' {fuse:0}'), ticks=0)

    def _listen_back(self, start: float) -> None:
        """How far from its moment each sound really was."""
        begin = self.recorder.at(start) - 1
        for m in self.musicians:
            loud = self.recorder.loudness(m.player.pid, begin, begin + self.song.seconds + 2)
            hits, peaks = self.song.parts[m.part], []
            for at, _ in hits:
                here = int((at + 1) * 1000)
                peaks.append(max(loud[here:here + 80], default=0))
                if (found := onset(loud, here - 60, here + 60)) is not None:
                    m.off.append((found - here) / 1000)
            size = sorted(abs(one) for one in m.off)
            m.player.check('is heard', len(size) >= 0.7 * len(hits), [len(size), len(hits)])
            if size:
                print(f'game {m.player.number:2} {m.part:8} {len(hits):3} sounds, {len(size):3} heard, loud {median(peaks):5.0f}' +
                      ('' if m.part in EARLY else f', middle {median(m.off) * 1000:+3.0f} ms, half of them within {median(size) * 1000:2.0f} ms, nine of ten within {size[len(size) * 9 // 10] * 1000:2.0f} ms'), flush=True)
        print(f'The latest step was {self.latest} ms late. The games corrected themselves {self.corrected} times.', flush=True)

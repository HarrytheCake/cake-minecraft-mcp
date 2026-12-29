"""What a game does in show.py: seventeen things to do in a flat world, at random and faster than a person can. No two games do the same at once."""
from __future__ import annotations

import math
import random
import re

import anyio
from many_games import COLOURS, One

DIG = 25  # degrees down: deeper would dig away the ground under its own feet, and below that is the void
EYES = 1.62
REACH = 6  # of the area that is cleared, beyond what the player can reach
SKIPPED = 0.05  # the part of its steps that may come too early or too late for the game
CHESTS = ('simple_dungeon', 'abandoned_mineshaft', 'desert_pyramid', 'jungle_temple', 'end_city_treasure', 'nether_bridge')
SWITCH = re.compile(r': (ON|OFF)(\u00a7r)?$')
OLD_ITEMS = {'glowstone': 'glowstone', 'note_block': 'noteblock', 'oak_fence_gate': 'fence_gate', 'firework_rocket': 'fireworks', 'oak_log': 'log'}
ANIMALS = ('pig', 'cow', 'sheep', 'chicken')
LINES = ('Hello from game {n}!', 'so many games, one screen', 'who needs a keyboard?', 'beep boop', 'game {n} is typing very fast', 'diamonds!!! {r}',
         'is this fast enough?', 'random number: {r}', 'nobody touched the mouse', 'o/', 'cake is not a lie', '/time set {t}')

Step = dict


def aim(x: float, y: float, z: float) -> list[float]:
    """Yaw and pitch from the eyes of a player at 0.5, 0, 0.5 to a point. The ground is at 0."""
    x, y, z = x - 0.5, y - EYES, z - 0.5
    return [round(math.degrees(math.atan2(z, x)) - 90, 2), round(-math.degrees(math.atan2(y, math.hypot(x, z))), 2)]


def on_ground(x: int, z: int, *keys: str) -> Step:
    """Looks at the top of the ground there."""
    return {'look': aim(x + 0.5, 0, z + 0.5), 'keys': list(keys)}


class Program:
    """Gives each game something that no other game does now, and that it has done least itself."""

    def __init__(self) -> None:
        self.running: set[str] = set()

    def next(self, player: 'Player') -> str:
        free = [name for name in ACTIVITIES if name not in self.running]
        least = min(player.done.get(name, 0) for name in free)
        name = player.random.choice([name for name in free if player.done.get(name, 0) == least])
        self.running.add(name)
        player.done[name] = player.done.get(name, 0) + 1
        return name


class Player(One):
    """One game that plays by itself. What is random comes from the seed and the game's number."""

    def __init__(self, s: One, seed: int):
        super().__init__(s.client, s.number, s.game, {'minecraft': s.about.split()[0], 'loader': s.about.split()[1], 'run_folder': str(s.run_folder)})
        self.pid, self.random = s.pid, random.Random(f'{seed} {s.number}')
        self.y = 4 if self.old else -60  # the first free layer of a flat world
        self.done: dict[str, int] = {}
        self.actions, self.busy, self.problems, self.holds_now, self.now = 0, 0.0, {}, (), ''
        colours = [COLOURS[(self.number + n) % len(COLOURS)] for n in range(5)]
        self.blocks = (*(f'{one}_concrete' for one in colours), 'glowstone', 'glass', 'stone', 'snowball')

    def check(self, what: str, ok: bool, seen: object = None) -> None:
        super().check(f'{self.now}: {what}' if self.now else what, ok, seen)

    def item(self, name: str) -> str:
        if not self.old:
            return name
        if name.endswith('_concrete'):
            return f'concrete 1 {COLOURS.index(name.removesuffix("_concrete"))}'
        return OLD_ITEMS.get(name, name)

    async def play(self, steps: list[Step], start: float | None = None) -> int:
        """Returns the position in the log just before it, or for steps with a clock, by how many milliseconds the latest one was late."""
        r = await self.call('play', steps=steps, **({} if start is None else {'start_time': start}))
        self.actions += r.get('keys', 0) + r.get('clicks', 0) + sum(('look' in one) + ('text' in one) + ('enter' in one) for one in steps[:r.get('played', 0)])
        self.busy += r.get('seconds', 0)
        for code, count in r.get('failed', {}).items():
            self.problems[code] = self.problems.get(code, 0) + count
        self.check('its steps are played', r.get('played') == len(steps) and sum(r['failed'].values()) <= SKIPPED * len(steps), r)
        return r.get('log_position' if start is None else 'latest_ms', 0)

    async def quick(self, *commands: str) -> None:
        for one in commands:
            await self.call('command', command=one, ticks=0)
        await self.answer('time query gametime', r'ime is \d')  # commands run in their order, so all the others are done by then
        await self.call('command', command='time query gametime', ticks=2)  # until the game itself knows what it holds

    async def answer(self, command: str, regex: str) -> str:
        """Waits until the game's server has run the command, however busy it is."""
        r = await self.call('command', command=command, ticks=0)
        found = await self.call('wait_log', regex=regex, position=r.get('log_position', 0), limit_s=20)
        if 'line' not in found:
            self.check('the server answers', False, found)
        return found.get('line', '')

    async def hold(self, *items: str) -> None:
        """These items from the first place of the hotbar on."""
        if items != self.holds_now:
            names = [self.item(one) for one in items]
            await self.quick('clear @p', *(f'give @p {" ".join([*name.split()[:1], "16" if name == "snowball" else "64", *name.split()[2:]])}' for name in names))
            self.holds_now = items

    async def area(self) -> None:
        """Puts the ground back and the player on it."""
        y, floor = self.y, f'concrete {self.number - 1}' if self.old else f'{COLOURS[self.number - 1]}_concrete'
        far = 3 + REACH
        await self.quick(f'fill -{far} {y} -{far} {far} {y + 8} {far} air', f'fill -{far} {y - 3} -{far} {far} {y - 1} {far} {floor}', 'kill @e[type=!player]',
                         f'tp @p 0.5 {y} 0.5 0 0')

    async def filled(self, command: str) -> int:
        """How many blocks a fill command changed."""
        found = re.search(r'(\d+) block', await self.answer(command, r'\[CHAT\].*block'))  # or "No blocks were filled"
        return int(found[1]) if found else 0

    async def in_the_way(self) -> int:
        return await self.filled(f'fill -7 {self.y} -7 7 {self.y + 8} 7 air')

    def looks(self, count: int, low: float, high: float) -> list[list[float]]:
        return [[round(self.random.uniform(-180, 180), 1), round(self.random.uniform(low, high), 1)] for _ in range(count)]

    def step(self, look: list[float], *keys: str) -> Step:
        return {'look': [look[0], min(look[1], DIG)] if 'key.attack' in keys else look, 'keys': list(keys)}

    def any_block(self) -> str:
        return f'key.hotbar.{self.random.randint(1, 8)}'

    # What it can do. Each starts with an empty area and may leave it as it likes.

    async def walls(self) -> None:
        await self.hold(*self.blocks)
        await self.play([self.step(look, *(['key.attack'] if n % 8 == 7 else [self.any_block(), 'key.use'])) for n, look in enumerate(self.looks(110, 15, 45))])
        placed = await self.in_the_way()
        self.check('leaves blocks', placed > 8, placed)

    async def smashing(self) -> None:
        y, put = self.y, 0
        for ring in (4, 3, 2):
            await self.quick(f'fill -{ring} {y} -{ring} {ring} {y + 4} {ring} {self.random.choice(("glass", "glowstone", "stone", "bookshelf"))}',
                             f'fill -{ring - 1} {y} -{ring - 1} {ring - 1} {y + 4} {ring - 1} air')
            put += (2 * ring + 1) ** 2 * 5 - (2 * ring - 1) ** 2 * 5
        await self.play([self.step(look, 'key.attack') for look in self.looks(120, -40, DIG)])
        left = await self.in_the_way()
        self.check('takes blocks away', 0 < left < put - 20, [left, put])

    async def everything(self) -> None:
        await self.hold(*self.blocks)
        await self.play([self.step([(n * 47) % 360 - 180, look[1]], *self.random.choice(([self.any_block(), 'key.use'], ['key.attack'], ['key.hotbar.9', 'key.use'])))
                         for n, look in enumerate(self.looks(120, -30, 80))])

    async def snowballs(self) -> None:
        await self.hold(*self.blocks)
        await self.play([self.step(look, 'key.hotbar.9', 'key.use') for look in self.looks(100, -60, 0)])

    async def mosaic(self) -> None:
        """A pattern on the ground, the farthest places first, so that nothing is in the way."""
        await self.hold(*self.blocks)
        rule = self.random.choice((lambda x, z: x * x + z * z, lambda x, z: abs(x) + abs(z), lambda x, z: max(abs(x), abs(z)), lambda x, z: x * z, lambda x, z: x + 2 * z))
        places = sorted(((x, z) for x in range(-3, 4) for z in range(-3, 4) if (x, z) != (0, 0)), key=lambda one: -(one[0] ** 2 + one[1] ** 2))
        for _ in range(2):
            shift = self.random.randrange(8)
            await self.play([on_ground(x, z, f'key.hotbar.{(rule(x, z) + shift) % 8 + 1}', 'key.use') for x, z in places] + [{'look': [n * 24 % 360 - 180, 55]} for n in range(16)])
            placed = await self.in_the_way()
            self.check('is complete', placed >= 44, placed)

    async def redstone(self) -> None:
        """A lever, dust, three repeaters with different delays, and three lamps that light up one after the other."""
        await self.hold('redstone_lamp', 'repeater', 'redstone', 'lever')
        steps = [on_ground(x, 4, 'key.hotbar.1', 'key.use') for x in (-1, 0, 1)]
        for x in (-1, 0, 1):
            steps += [on_ground(x, 3), on_ground(x, 3, 'key.hotbar.2', 'key.use')]  # looks first: a repeater faces the way the player does
        steps += [on_ground(x, 2, 'key.hotbar.3', 'key.use') for x in (-1, 0, 1)]
        steps += [on_ground(-2, 2), on_ground(-2, 2, 'key.hotbar.4', 'key.use')]
        steps += [{'look': aim(x + 0.5, 0.08, 3.5), 'keys': ['key.use']} for x in (0, 1, 1, 1)]
        lever = {'look': aim(-1.5, 0.2, 2.5), 'keys': ['key.use']}
        for _ in range(9):
            steps += [lever, *([{'look': aim(self.random.uniform(-1, 2), 0.5, 4)}] * 9)]
        await self.play(steps)  # nine times: the last one switches it on
        lit = [await self.becomes(x, self.y, 4, 'redstone_lamp[lit=true]', 5) for x in (-1, 0, 1)]
        self.check('lights its lamps', all(lit), lit)

    async def music(self) -> None:
        await self.hold('note_block')
        await self.quick(f'fill -3 {self.y - 1} 3 3 {self.y - 1} 3 {self.random.choice(("gold_block", "clay", "packed_ice"))}')  # what is below makes the sound
        steps = [on_ground(x, 3, 'key.hotbar.1', 'key.use') for x in (-3, 3, -2, 2, -1, 1, 0)]  # the outer ones first: a neighbour would be in the way
        for n in range(110):
            x = self.random.randint(-3, 3) if n % 14 > 6 else n % 14 - 3
            steps.append({'look': aim(x + 0.5, 0.5, 3.1), 'keys': ['key.use']})
        await self.play(steps)
        self.check('has its note blocks', await self.becomes(3, self.y, 3, 'noteblock' if self.old else 'note_block', 5), None)

    async def explosion(self) -> None:
        await self.hold('tnt', 'redstone_block', *self.blocks[:6], 'snowball')
        steps = [on_ground(x, 4, 'key.hotbar.1', 'key.use') for x in (-1, 0, 1)] + [on_ground(0, 3, 'key.hotbar.2', 'key.use')]
        steps += [self.step(look, 'key.hotbar.9', 'key.use') for look in self.looks(100, -50, 10)]
        await self.play(steps)
        self.check('leaves a hole', await self.becomes(0, self.y - 1, 4, 'air', 5), None)

    async def gates(self) -> None:
        await self.hold('oak_fence_gate')
        steps = [on_ground(x, 3, 'key.hotbar.1', 'key.use') for x in (-2, 2, -1, 1, 0)]
        steps += [{'look': aim(self.random.randint(-2, 2) + 0.5, 0.6, 3.5), 'keys': ['key.use']} for _ in range(120)]
        await self.play(steps)
        found = await self.in_the_way()
        self.check('are all there', found == 5, found)

    async def animals(self) -> None:
        if self.old:
            await self.quick('clear @p', *(f'give @p spawn_egg 64 0 {{EntityTag:{{id:"minecraft:{one}"}}}}' for one in ANIMALS))
            self.holds_now = ()
        else:
            await self.hold(*(f'{one}_spawn_egg' for one in ANIMALS))
        steps = [self.step(look, f'key.hotbar.{self.random.randint(1, 4)}', 'key.use') for look in self.looks(40, 25, 40)]
        steps += [{'look': look} if n % 3 else self.step(look, 'key.attack') for n, look in enumerate(self.looks(60, 0, DIG))]
        await self.play(steps)
        self.check('are there', await self.pigs() is True, None)

    async def rockets(self) -> None:
        await self.hold('firework_rocket')
        await self.play([{'look': look, 'keys': ['key.use']} if n % 2 else {'look': [look[0], -70]} for n, look in enumerate(self.looks(100, 25, 60))])

    async def chest(self) -> None:
        loot = f'{{LootTable:"minecraft:chests/{self.random.choice(CHESTS)}"}}'
        await self.hold(*self.blocks)
        await self.quick(f'setblock 0 {self.y} 2 chest 2 replace {loot}' if self.old else f'setblock 0 {self.y} 2 chest{loot}')
        if slots := await self.opened(63):
            free = [slot['id'] for number, slot in slots.items() if number < 54]  # not the hotbar
            await self.play([{'clicks': [{'target': self.random.choice(free), 'button': self.random.choice(('left', 'left', 'right')),
                                          'shift': self.random.random() < 0.15} for _ in range(1 if self.old else 3)]} for _ in range(100)])
        self.holds_now = ()  # its inventory holds things of the chest now

    async def crafting(self) -> None:
        await self.hold(*self.blocks)
        await self.quick(f'setblock 0 {self.y} 2 crafting_table', *[f'give @p {self.item("oak_log")} 64'] * 2, 'give @p iron_ingot 64')
        if slots := await self.opened(46):
            grid, own = ([slots[number]['id'] for number in numbers] for numbers in (range(1, 10), range(10, 37)))
            logs = [slot['id'] for number, slot in slots.items() if number >= 10 and slot.get('item', '').endswith(self.item('oak_log'))]
            steps = [{'clicks': [{'target': logs[0]}]}, {'clicks': [{'target': grid[0]}]}, {'clicks': [{'target': slots[0]['id'], 'shift': True}]}] if logs else []
            for n in range(110):
                clicks = [{'target': self.random.choice(grid if n % 2 else own), 'button': self.random.choice(('left', 'right', 'right'))} for _ in range(1 if self.old else 2)]
                steps.append({'clicks': clicks if n % 5 else [{'target': slots[0]['id'], 'shift': True}]})
            await self.play(steps)
            planks = any('planks' in slot.get('item', '') for slot in (await self.slots()).values())
            self.check('makes planks', planks, None)
        self.holds_now = ()

    async def opened(self, count: int) -> dict[int, dict]:
        await self.call('use', block=[0, self.y, 2], ticks=1)
        end, slots = anyio.current_time() + 5, {}
        while len(slots) != count and anyio.current_time() < end:  # the game's server answers when it has time
            slots = await self.slots()
        self.check('opens', len(slots) == count, len(slots))
        return slots if len(slots) == count else {}

    async def open_switches(self) -> list[str]:
        """Buttons that only turn something on and off in this copy's settings."""
        await self.call('type', key='escape')
        await self.call('click', text='Options...')
        await self.call('click', text='Skin Customization...')
        found = [one['id'] for one in (await self.call('screen')).get('widgets', []) if SWITCH.search(one['text'])]
        self.check('are there', len(found) >= 6, found)
        return found

    async def switches(self) -> None:
        if found := await self.open_switches():
            await self.play([{'clicks': [{'target': self.random.choice(found)} for _ in range(1 if self.old else 5)]} for _ in range(60)])

    async def chatting(self) -> None:
        steps, lines = [], []
        for line in self.random.sample(LINES, 9):
            line = line.format(n=self.number, r=self.random.randrange(10**6), t=self.random.randrange(0, 12000, 1000))
            middle = len(line) // 2
            steps += [{'keys': ['key.chat']}, {'text': line[:middle]}, {'text': line[middle:]}, {'enter': True}]
            lines += [line] if line[0] != '/' else []
        position = await self.play(steps)
        await anyio.sleep(0.5)
        said = '\n'.join((await self.call('read_chat', position=position)).get('chat', []))
        self.check('all lines arrive', all(line in said for line in lines), [lines, said])

    async def doors(self) -> None:
        low, high = ('wooden_door 1', 'wooden_door 8') if self.old else (f'oak_door[facing=south,half={one}]' for one in ('lower', 'upper'))
        await self.quick(*(f'setblock {x} {self.y + up} 3 {half}' for x in range(-2, 3) for up, half in ((0, low), (1, high))))
        await self.play([{'look': aim(self.random.randint(-2, 2) + 0.906, 0.8, 3.094), 'keys': ['key.use']} for _ in range(120)])
        found = await self.in_the_way()
        self.check('are all there', found in (5, 10), found)  # some versions count the halves, some the doors

    async def pistons(self) -> None:
        """A lever that moves three of them."""
        await self.piston_machine()
        lever = {'look': aim(0.5, 0.2, 2.5), 'keys': ['key.use']}
        steps = []
        for _ in range(21):
            steps += [lever, *([{'look': aim(self.random.uniform(-1, 2), 1.5, 3)}] * 5)]
        await self.play(steps)  # 21 times: the last one pushes them up
        self.check('are up', await self.becomes(0, self.y + 2, 3, 'glowstone', 5), None)

    async def piston_machine(self) -> None:
        piston, lever = ('sticky_piston 1', 'lever 5') if self.old else ('sticky_piston[facing=up]', 'lever[face=floor]')
        await self.quick(*(f'setblock {x} {self.y + up} {z} {one}' for x, z in ((-1, 2), (0, 3), (1, 2)) for up, one in ((0, piston), (1, 'glowstone'))),
                         f'setblock 0 {self.y} 2 {lever}')

    async def on_and_on(self, program: Program, end: anyio.Event) -> None:
        await self.call('command', command=f'say mark <{self.number}>')
        await self.quick('gamemode creative', 'time set day', 'weather clear')
        while not end.is_set():
            self.now = program.next(self)
            try:
                await self.area()
                await getattr(self, self.now)()
                await self.close()
            finally:
                program.running.discard(self.now)
        self.now = ''


ACTIVITIES = ('walls', 'smashing', 'everything', 'snowballs', 'mosaic', 'redstone', 'music', 'explosion', 'gates', 'animals', 'rockets', 'chest', 'crafting', 'switches',
              'chatting', 'doors', 'pistons')

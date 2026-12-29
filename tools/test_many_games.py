"""many_games.py must not report a pass that isn't one. With a stand-in for the MCP client, without a game."""
from types import SimpleNamespace

import anyio
import many_games
import pytest


class FakeClient:
    """All games do what they should, unless a test changes one answer."""

    def __init__(self, folder):
        self.folder, self.games, self.marks, self.change = folder, 0, {}, {}

    async def call_tool(self, tool, args, progress_callback=None):
        game = args.get('game')
        if tool == 'mc_start':
            self.games += 1
            r = {'game': f'g{self.games}', 'minecraft': '1.20.4', 'loader': 'fabric', 'seconds': 1, 'run_folder': str(self.folder / f'g{self.games}')}
        elif tool == 'mc_command':
            if args['command'].startswith('say mark'):
                self.marks[game] = [args['command']]
            r = {'chat': []}
        elif tool == 'mc_screenshot':
            r = {'width': 480, 'height': 270, 'path': str(self.folder / game / 'screenshots/1.png')}
        else:
            r = {'mc_status': {'games': []}, 'mc_stop': {'result': 'closed_by_itself'}, 'mc_screen': {'screen': None},
                 'mc_read_chat': {'chat': self.marks.get(game, []), 'position': 9}}[tool]
        if change := self.change.get((tool, game)) or self.change.get((tool, self.games if tool == 'mc_start' else None)):
            r = await change() if callable(change) else change
        return SimpleNamespace(structured_content=r)


@pytest.fixture
def play(tmp_path, monkeypatch):
    async def fine(s):
        await anyio.sleep(0.05)
        s.check('its test', True)

    for name, stand_in in {'prepare': lambda *_: None, 'process_of': lambda _: 0, 'memory_of': lambda _: 0, 'shades': lambda _: 99, 'TESTS': [fine] * 12}.items():
        monkeypatch.setattr(many_games, name, stand_in)

    def run(change, games=2):
        client = FakeClient(tmp_path)
        client.change = change
        return anyio.run(many_games.round_of, client, games, ['p@1G'], 1)
    return run


def test_all_right(play, capsys):
    assert play({}) is True
    assert '2 of 2 games, 0 failed\n' in capsys.readouterr().out


def test_too_little_memory_is_no_pass(play, capsys):
    assert play({('mc_start', 2): {'error': {'code': 'NOT_ENOUGH_MEMORY', 'message': 'no'}}}) is False
    assert '1 of 2 games, 0 failed, NOT COMPLETE' in capsys.readouterr().out
    assert play({('mc_start', 1): {'error': {'code': 'NOT_ENOUGH_MEMORY', 'message': 'no'}}}, games=1) is False


@pytest.mark.parametrize('least_free, all_ready', [(0, True), (3, True), (99, False)])
def test_starts_some_at_a_time(play, monkeypatch, least_free, all_ready):
    loading, most, done = 0, 0, []

    async def start(client, number, profiles, progress):
        nonlocal loading, most
        if loading >= least_free > 0 or least_free == 99 and number > 5:  # too little memory for so many at once, or for a sixth
            return None
        loading += 1
        most = max(most, loading)
        await anyio.sleep(0.01 * (1 + number % 3))
        loading -= 1
        return number

    async def ready(s):
        done.append(s)

    async def work():
        with anyio.fail_after(5):
            await many_games.start_all(None, 12, ['p@1G'], 4, ready)
    monkeypatch.setattr(many_games, 'start', start)
    anyio.run(work)
    assert sorted(done) == list(range(1, 13 if all_ready else 6)) and most == (least_free if least_free == 3 else 4)


def test_a_status_that_never_answers_counts(play, monkeypatch, capsys):
    async def slow(s):
        await anyio.sleep(2.2)
        s.check('its test', True)

    async def never():
        await anyio.sleep(60)
    monkeypatch.setattr(many_games, 'TESTS', [slow] * 12)
    assert play({('mc_status', None): never}, games=1) is False
    assert '2 over 2 s' in capsys.readouterr().out  # the one during the test, and the last one


@pytest.mark.parametrize('change', [
    {('mc_read_chat', 'g2'): {'chat': ['say mark <2>', 'say mark <1>'], 'position': 9}},
    {('mc_read_chat', 'g2'): {'chat': ['say mark <1>'], 'position': 9}},
    {('mc_read_chat', 'g2'): {'error': {'code': 'NOT_RUNNING', 'message': ''}}},
    {('mc_screenshot', 'g2'): {'width': 480, 'height': 270, 'path': 'elsewhere/g1/1.png'}},
    {('mc_screenshot', 'g2'): {'error': {'code': 'GAME_CRASHED', 'message': ''}}},
    {('mc_stop', 'g2'): {'result': 'crashed_while_closing'}},
    {('mc_status', None): {'games': [], 'ended': [{'game': 'g2', 'state': 'crashed'}]}},
])
def test_trouble_in_one_game_counts(play, change):
    assert play(change) is False


def test_an_error_in_one_test_leaves_the_others_their_results(play, monkeypatch, capsys):
    async def broken(s):
        raise ValueError('a bug')

    async def fine(s):
        s.check('its test', True)
    monkeypatch.setattr(many_games, 'TESTS', [broken, fine] * 6)
    assert play({}) is False
    out = capsys.readouterr().out
    assert 'ValueError: a bug' in out and 'ok   its test' in out


def test_options_keep_bytes_of_another_encoding(tmp_path, monkeypatch):
    copy = tmp_path / 'copy'
    copy.mkdir()
    (copy / 'options.txt').write_bytes('resourcePacks:["材质"]\nguiScale:3\n'.encode('gbk'))
    monkeypatch.setattr(many_games, 'load_by_name', lambda *_: None)
    monkeypatch.setattr(many_games, 'in_copy', lambda *_: SimpleNamespace(run_dir=copy))
    monkeypatch.setattr(many_games, 'copy_run_folder', lambda *_: None)
    many_games.prepare('p', 81, {'maxFps': 60})
    lines = (copy / 'options.txt').read_bytes().splitlines()
    assert '材质'.encode('gbk') in lines[0] and b'guiScale:3' not in lines and b'overrideWidth:480' in lines
    assert b'maxFps:60' in lines and b'maxFps:30' not in lines


def test_sixteen_games_fill_the_screen():
    assert [many_games.spot(n) for n in (1, 4, 5, 16)] == [(0, 0), (1440, 0), (0, 270), (1440, 810)]
    assert len(set(many_games.COLOURS)) == many_games.MOST == 16

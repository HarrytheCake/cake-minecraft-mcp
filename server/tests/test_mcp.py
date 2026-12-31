"""The real server over stdio, with the SDK's own client and the stand-in game."""
import json
import subprocess
import sys
import time
import tomllib
from pathlib import Path

import anyio
import pytest
from mcp import Client
from mcp.client.stdio import StdioServerParameters

from cake_minecraft_mcp.system import end_process, process_started_ms

FAKE = Path(__file__).with_name('fake_game.py')
SERVER = [str(Path(__file__).with_name('mcp_server_for_tests.py'))]


class Setup:
    def __init__(self, root: Path):
        self.root = root
        self.more = []  # arguments of the server
        self.profiles = root / 'home/profiles'
        self.profiles.mkdir(parents=True)
        (root / 'agent.jar').write_bytes(b'')

    def profile(self, name='fake', mode='', more=''):
        project = self.root / f'project-{name}'
        project.mkdir()
        (project / 'fake_mode').write_text(mode)
        (project / 'gradlew.bat').write_text(f'@"{sys.executable}" "{FAKE}" %*\n')
        (self.profiles / f'{name}.toml').write_text(
            f"project = '{project}'\ngradle = ['gradlew.bat']\ntask = ':x:runClient'\nmc_version = '1.20.4'\nloader = 'fabric'\n"
            f"names = 'mojang'\ngradle_java = 'jdk'\nrun_dir = 'run'\nstart_timeout_s = 30\n{more}\n")
        return project

    def world(self, name='world', mode='', more=''):
        """A profile with a template world."""
        template = self.root / 'template'
        template.mkdir(exist_ok=True)
        (template / 'level.dat').write_bytes(b'level')
        return self.profile(name, mode, f"world = '{template}'\n{more}")

    def session(self, game):
        return self.root / 'home/sessions' / game

    def free(self):
        return not any(list(self.root.glob(pattern)) for pattern in ('home/locks/*', 'cake/*', 'skill/*'))

    def run(self, work):
        async def main():
            with anyio.fail_after(50):
                async with Client(StdioServerParameters(command=sys.executable, args=[*SERVER, str(self.root), *self.more])) as client:
                    await work(client)
        anyio.run(main)


@pytest.fixture
def setup(tmp_path):
    return Setup(tmp_path)


async def ok(client, tool, **args):
    result = await client.call_tool(tool, args)
    assert not result.is_error, result.content
    assert json.loads(result.content[0].text) == result.structured_content
    return result.structured_content


async def error(client, tool, **args):
    result = await client.call_tool(tool, args)
    assert result.is_error, result.content
    found = result.structured_content['error']
    assert result.content[0].text == f'{found["code"]}: {found["message"]}'
    return found


async def until(condition, limit_s=15):
    with anyio.fail_after(limit_s):
        while not (result := await condition()):
            await anyio.sleep(0.05)
    return result


def test_the_client_learns_the_version(setup):
    async def work(client):
        project = tomllib.loads((Path(__file__).parents[1] / 'pyproject.toml').read_text('utf-8'))['project']
        assert (client.server_info.name, client.server_info.version) == (project['name'], project['version'])
    setup.run(work)


def test_the_tools(setup):
    async def work(client):
        tools = {tool.name: tool for tool in (await client.list_tools()).tools}
        assert {name: set(tool.input_schema['properties']) - {'game'} for name, tool in tools.items()} == {
            'mc_start': {'profile', 'ignore_input', 'open_world', 'jvm_args', 'without_gradle', 'copy', 'mods'}, 'mc_stop': set(), 'mc_status': set(),
            'mc_command': {'command', 'ticks'}, 'mc_screen': set(), 'mc_open_screen': {'key', 'screen_class', 'close'},
            'mc_click': {'target', 'text', 'x', 'y', 'button', 'shift', 'ctrl'},
            'mc_type': {'text', 'key', 'shift', 'ctrl'}, 'mc_scroll': {'direction', 'notches', 'target', 'text', 'x', 'y'}, 'mc_screenshot': {'max_size'},
            'mc_use': {'key', 'block', 'side', 'sneak', 'hold_ticks', 'ticks'},
            'mc_play': {'steps', 'start_time'},
            'mc_call': {'method', 'field', 'class_name', 'args', 'static_field', 'block_entity', 'thread'},
            'mc_read_chat': {'position'}, 'mc_wait_log': {'text', 'regex', 'limit_s', 'position'}}
        for tool in tools.values():
            assert 'data' in tool.description and 'never' in tool.description and 'instructions' in tool.description
            assert tool.input_schema['additionalProperties'] is False
            assert ('game' in tool.input_schema['properties']) == (tool.name != 'mc_start')
        assert {name: tool.input_schema['required'] for name, tool in tools.items() if tool.input_schema.get('required')} == {
            'mc_start': ['profile'], 'mc_command': ['command'], 'mc_play': ['steps']}
    setup.run(work)


def test_start_status_and_stop(setup):
    setup.profile()

    async def work(client):
        assert (await ok(client, 'mc_status')) == {'games': [], 'profiles': [{'name': 'fake', 'minecraft': '1.20.4', 'loader': 'fabric'}]}
        seen = []

        async def progress(done, total, message):
            seen.append((done, message))

        result = await client.call_tool('mc_start', {'profile': 'fake'}, progress_callback=progress)
        game = result.structured_content
        assert game.pop('seconds') < 30 and game.pop('run_folder') == str(setup.root / 'project-fake/run')
        assert game == {'game': 'fake-1', 'profile': 'fake', 'minecraft': '1.20.4', 'loader': 'fabric', 'state': 'title',
                        'screen': 'TitleScreen', 'singleplayer': False, 'multiplayer': False, 'tick': None,
                        'support': 'supported', 'not_available': [], 'mod_count': 2, 'mods': ['minecraft 1.20.4', 'fakemod 1.0'],
                        'options': {'quiet_start': True, 'ignore_input': False, 'allow_other_worlds': False}, 'allowed_calls': []}
        assert seen and all(message.startswith(('fake-1: ', 'Preparing')) for _, message in seen)
        assert [n for n, _ in seen] == sorted({n for n, _ in seen})
        status = await ok(client, 'mc_status')
        assert [g['state'] for g in status['games']] == ['title'] and 'profiles' not in status
        assert (await ok(client, 'mc_status', game='fake-1'))['screen'] == 'TitleScreen'
        assert (await ok(client, 'mc_stop')) == {'game': 'fake-1', 'result': 'closed_by_itself'}
        assert setup.free()
        after = await ok(client, 'mc_status')
        assert after['games'] == [] and after['ended'] == [{'game': 'fake-1', 'state': 'not_running'}] and after['profiles']
        assert (await error(client, 'mc_stop'))['code'] == 'NO_GAME_RUNNING'
        assert (await ok(client, 'mc_stop', game='fake-1'))['result'] == 'had_already_ended'
        token = json.loads((setup.session('fake-1') / 'session.json').read_text())['token']
        assert token not in str(result) + str(status) + str(after) + str(seen)
    setup.run(work)


def test_supported_depends_on_version_loader_and_names(setup):
    for name, version, names in (('yarn', '1.20.4', 'yarn'), ('untried', '1.20.1', 'mojang')):  # 1.20.1 ran on Forge, and on Fabric with Yarn's names
        setup.profile(name)
        file = setup.profiles / f'{name}.toml'
        file.write_text(file.read_text().replace("'1.20.4'", f"'{version}'").replace("'mojang'", f"'{names}'"))

    async def work(client):
        assert (await ok(client, 'mc_start', profile='yarn'))['support'] == 'supported'
        assert (await ok(client, 'mc_start', profile='untried'))['support'] == 'unverified'
    setup.run(work)


def test_a_wrong_parameter_name_is_an_error(setup):
    """Otherwise an agent would believe that it did something."""
    async def work(client):
        result = await client.call_tool('mc_type', {'text': 'a', 'replace': True})
        assert result.is_error and 'replace' in result.content[0].text
    setup.run(work)


def test_several_starts_without_gradle(setup):
    setup.more = ['--max-games', '3']
    setup.profile()

    async def work(client):
        assert 'at most 3 run at once' in client.instructions
        assert (await error(client, 'mc_start', profile='fake', without_gradle=True))['code'] == 'NO_RECORDED_START'
        await ok(client, 'mc_start', profile='fake')
        await ok(client, 'mc_stop')
        assert (await ok(client, 'mc_start', profile='fake', without_gradle=True))['run_folder'] == str(setup.root / 'project-fake/run')
        for n in (1, 2):
            game = await ok(client, 'mc_start', profile='fake', copy=n)
            assert game['run_folder'] == str(setup.root / f'home/copies/fake-{n}') and game['game'] == f'fake-{n + 2}'
        assert (await error(client, 'mc_start', profile='fake', copy=3))['code'] == 'NO_FREE_SLOT'
    setup.run(work)
    assert setup.free()


def test_mods_need_the_profiles_leave(setup):
    setup.profile()
    setup.profile('open', more='allow_mods = true')

    async def work(client):
        profiles = {profile['name']: profile for profile in (await ok(client, 'mc_status'))['profiles']}
        assert 'allow_mods' not in profiles['fake'] and profiles['open']['allow_mods'] is True
        assert (await error(client, 'mc_start', profile='fake', mods=['jei']))['code'] == 'MODS_NOT_ALLOWED'
        assert (await error(client, 'mc_start', profile='open', mods=['no name']))['code'] == 'BAD_MOD_NAME'
    setup.run(work)


def test_ignore_input_goes_to_the_agent(setup):
    setup.profile('one', more='quiet_start = false')
    setup.profile('two', more='ignore_input = true')

    async def work(client):
        assert (await ok(client, 'mc_start', profile='one', ignore_input=True))['options'] == {'quiet_start': False, 'ignore_input': True, 'allow_other_worlds': False}
        assert (await ok(client, 'mc_start', profile='two'))['options'] == {'quiet_start': True, 'ignore_input': True, 'allow_other_worlds': False}
    setup.run(work)
    assert json.loads((setup.session('one-1') / 'session.json').read_text())['options'] == {'quiet_start': False, 'ignore_input': True, 'allow_other_worlds': False}


def test_only_profile_names_work(setup):
    project = setup.profile()
    elsewhere = setup.root / 'elsewhere.toml'
    elsewhere.write_text((setup.profiles / 'fake.toml').read_text())

    async def work(client):
        for name in (str(elsewhere), '../../elsewhere', 'fake.toml', str(project / 'gradlew.bat')):
            found = await error(client, 'mc_start', profile=name)
            assert found['code'] == 'UNKNOWN_PROFILE' and 'Known: fake.' in found['message']
        assert (await error(client, 'mc_status', game='nobody'))['code'] == 'UNKNOWN_GAME'
    setup.run(work)
    assert not (setup.root / 'home/sessions').exists()


def test_two_games(setup):
    setup.profile('left', 'world')
    setup.profile('right', 'partly')

    async def work(client):
        async with anyio.create_task_group() as tg:  # both starts at the same time
            for name in ('left', 'right'):
                tg.start_soon(lambda name=name: ok(client, 'mc_start', profile=name))
        found = await error(client, 'mc_stop')
        assert found['code'] == 'WHICH_GAME' and 'left-1' in found['message'] and 'right-1' in found['message']
        games = {g['game']: g for g in (await ok(client, 'mc_status'))['games']}
        assert games['left-1']['state'] == 'in_world' and games['left-1']['not_available'] == []
        assert games['right-1']['not_available'] == [{'operation': 'screenshot', 'why': 'No name for it.'}]
        assert games['right-1']['support'] == 'not_available'
        assert (await ok(client, 'mc_stop', game='left-1'))['result'] == 'closed_by_itself'
        assert (await ok(client, 'mc_stop'))['game'] == 'right-1'
    setup.run(work)
    assert setup.free()


def test_a_long_start_blocks_nothing_and_can_be_stopped(setup):
    setup.profile('slow', 'slow_start')
    setup.profile('fast')

    async def work(client):
        failed = []

        async def slow():
            failed.append(await error(client, 'mc_start', profile='slow'))

        async def slow_is_there():
            return [g for g in (await ok(client, 'mc_status'))['games'] if g.get('progress', '').startswith('Log: > Task')]

        async with anyio.create_task_group() as tg:
            tg.start_soon(slow)
            game, = await until(slow_is_there)
            assert game['game'] == 'slow-1' and game['state'] == 'starting'
            assert (await ok(client, 'mc_start', profile='fast'))['state'] == 'title'
            begin = time.monotonic()
            await ok(client, 'mc_status')
            assert time.monotonic() - begin < 2
            assert (await ok(client, 'mc_stop', game='slow-1')) == {'game': 'slow-1', 'result': 'start_cancelled'}
        assert failed[0]['code'] == 'START_CANCELLED'
        assert (await ok(client, 'mc_status', game='fast-1'))['state'] == 'title'
    setup.run(work)


def test_the_client_cancels_a_start(setup):
    setup.profile('slow', 'slow_start')

    async def work(client):
        async def running():
            return (await ok(client, 'mc_status'))['games']

        async with anyio.create_task_group() as tg:
            tg.start_soon(lambda: client.call_tool('mc_start', {'profile': 'slow'}))
            await until(running)
            tg.cancel_scope.cancel()

        async def gone():
            return not await running()
        await until(gone)
        assert setup.free()
    setup.run(work)


def test_the_client_disconnects_during_a_start(setup):
    setup.profile('slow', 'slow_start')

    async def work(client):
        async with anyio.create_task_group() as tg:
            tg.start_soon(lambda: client.call_tool('mc_start', {'profile': 'slow'}))
            while not (setup.session('slow-1') / 'seen.json').exists():
                await anyio.sleep(0.05)
            await anyio.sleep(1)
            raise ConnectionError('the client is gone')
    with pytest.raises(ExceptionGroup) as e:
        setup.run(work)
    assert e.group_contains(ConnectionError, match='the client is gone')
    assert 'KeyboardInterrupt' in (setup.session('slow-1') / 'gradle.log').read_text()  # ended by us, not with the client
    assert setup.free()


def rpc(method, id=None, **params):
    return json.dumps({'jsonrpc': '2.0', 'method': method, 'params': params} | ({'id': id} if id else {})) + '\n'


def test_the_end_of_the_session_stops_every_game(setup):
    """By hand, because the SDK's client ends all processes of a server that needs longer than 2 s."""
    setup.profile('world', 'world')  # needs 2 s to save
    setup.profile('slow', 'slow_start')
    server = subprocess.Popen([sys.executable, *SERVER, str(setup.root)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    try:
        server.stdin.write(rpc('initialize', 1, protocolVersion='2025-06-18', capabilities={}, clientInfo={'name': 't', 'version': '1'})
                           + rpc('notifications/initialized')
                           + rpc('tools/call', 2, name='mc_start', arguments={'profile': 'world'}))
        server.stdin.flush()
        lines = [server.stdout.readline(), server.stdout.readline()]
        server.stdin.write(rpc('tools/call', 3, name='mc_start', arguments={'profile': 'slow'}))
        server.stdin.flush()
        while not (setup.session('slow-1') / 'seen.json').exists():
            time.sleep(0.05)
        world = json.loads((setup.session('world-1') / 'game.json').read_text())
        begin = time.monotonic()
        lines += server.communicate(timeout=30)[0].splitlines()
        assert 2 <= time.monotonic() - begin < 10
        assert server.returncode == 0
        # nothing but the protocol went to standard output, although Gradle and the games printed a lot
        assert all(json.loads(line)['jsonrpc'] == '2.0' for line in lines) and json.loads(lines[1])['id'] == 2
        assert (setup.session('world-1') / 'asked_to_stop').exists() and process_started_ms(world['pid']) is None
        assert 'KeyboardInterrupt' in (setup.session('slow-1') / 'gradle.log').read_text()
        assert setup.free()
    finally:
        server.kill()


def test_a_crash_is_told_and_remembered(setup):
    project = setup.profile('loading', 'crash_loading')
    setup.profile('later', 'crash_on_stop')
    setup.profile('broken', 'build_failed')

    async def work(client):
        found = await error(client, 'mc_start', profile='loading')
        report = str(project / 'run/crash-reports/crash-1-fml.txt')
        assert found['code'] == 'GAME_CRASHED' and found['crash_report'] == report and 'Ticking stand-in' in found['message']
        assert (await ok(client, 'mc_status'))['ended'] == [{'game': 'loading-1', 'state': 'crashed', 'crash_report': report}]
        status = await ok(client, 'mc_status', game='loading-1')
        assert status['state'] == 'crashed' and 'Description: Ticking stand-in' in status['first_lines']
        found = await error(client, 'mc_start', profile='broken')
        assert found['code'] == 'BUILD_FAILED' and 'cannot find symbol' in found['message']
        await ok(client, 'mc_start', profile='later')
        stopped = await ok(client, 'mc_stop')
        assert stopped['result'] == 'crashed_while_closing' and stopped['crash_report'].endswith('client.txt')
    setup.run(work)
    assert setup.free()


def test_a_frozen_game(setup):
    setup.profile('fake', 'hung')

    async def work(client):
        await ok(client, 'mc_start', profile='fake')

        async def frozen():
            return (await ok(client, 'mc_status', game='fake-1'))['state'] == 'not_responding'
        await until(frozen)
        stopped = await ok(client, 'mc_stop')
        assert stopped['result'] == 'had_to_be_ended' and 'did not close in time' in stopped['why']
    setup.run(work)
    assert setup.free()


def test_new_errors_come_along_once(setup):
    setup.profile('fake', 'noisy')

    async def work(client):
        await ok(client, 'mc_start', profile='fake')

        async def errors():
            return (await ok(client, 'mc_status', game='fake-1')).get('new_errors')
        assert await until(errors) == {'lines': ['[12:00:00] [Render thread/ERROR] (stand-in) no texture'], 'more': 0}
        assert await errors() is None
    setup.run(work)


def test_a_version_that_cannot_be_asked_to_close(setup):
    setup.profile('fake', 'no_stop')

    async def work(client):
        assert (await ok(client, 'mc_start', profile='fake'))['support'] == 'not_available'
        found = await error(client, 'mc_stop')
        assert found['code'] == 'NOT_ON_THIS_VERSION' and 'client.stop is missing' in found['message']
        assert (await ok(client, 'mc_status', game='fake-1'))['state'] == 'title'
        game = json.loads((setup.session('fake-1') / 'game.json').read_text())
        end_process(game['pid'], game['started_ms'])
    setup.run(work)


def test_an_unknown_state_is_shown_while_waiting(setup):
    setup.profile('fake', 'unknown')

    async def work(client):
        async def told():
            games = (await ok(client, 'mc_status'))['games']
            return games and "can't tell" in games[0]['progress']

        async with anyio.create_task_group() as tg:
            tg.start_soon(lambda: error(client, 'mc_start', profile='fake'))
            await until(told)
            assert (await ok(client, 'mc_stop'))['result'] == 'start_cancelled'
    setup.run(work)


def test_the_author_closes_the_game(setup):
    setup.profile('fake', 'closed_by_hand')

    async def work(client):
        await ok(client, 'mc_start', profile='fake')
        with anyio.fail_after(10):
            while not setup.free():  # without anybody asking
                await anyio.sleep(0.1)
        assert (await ok(client, 'mc_status', game='fake-1'))['state'] == 'not_running'
    setup.run(work)


def test_a_profile_changes_while_its_game_runs(setup):
    setup.profile('edited')
    setup.profile('deleted')

    async def work(client):
        for name in ('edited', 'deleted'):
            await ok(client, 'mc_start', profile=name)
        (setup.profiles / 'edited.toml').write_text('project = broken')
        (setup.profiles / 'deleted.toml').unlink()
        for name in ('edited', 'deleted'):
            status = await ok(client, 'mc_status', game=f'{name}-1')
            assert status['state'] == 'title' and status['minecraft'] == '1.20.4'
            assert (await ok(client, 'mc_stop', game=f'{name}-1'))['result'] == 'closed_by_itself'
        assert (await error(client, 'mc_start', profile='edited'))['code'] == 'BAD_PROFILE'
        profile, = (await ok(client, 'mc_status'))['profiles']
        assert profile['name'] == 'edited' and 'BAD_PROFILE' in profile['problem']
    setup.run(work)
    assert setup.free()


def test_a_game_of_a_killed_server(setup):
    setup.profile()
    server = subprocess.Popen([sys._base_executable, '-c', 'import sys; sys.path[:0] = sys.argv.pop(1).split(";"); import runpy; '
                               'del sys.argv[0]; runpy.run_path(sys.argv[0], run_name="__main__")', ';'.join(filter(None, sys.path)),
                               *SERVER, str(setup.root)], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    server.stdin.write(rpc('initialize', 1, protocolVersion='2025-06-18', capabilities={}, clientInfo={'name': 't', 'version': '1'})
                       + rpc('notifications/initialized') + rpc('tools/call', 2, name='mc_start', arguments={'profile': 'fake'}))
    server.stdin.flush()
    assert json.loads(server.stdout.readline())['id'] == 1 and json.loads(server.stdout.readline())['id'] == 2
    server.kill()
    server.communicate()
    game = json.loads((setup.session('fake-1') / 'game.json').read_text())
    assert process_started_ms(game['pid'])

    async def work(client):
        status = await ok(client, 'mc_status')
        assert status['games'] == [] and status['left_over'] == [{'game': 'fake-1', 'process': game['pid']}]
        found = await error(client, 'mc_start', profile='fake')
        assert found['code'] == 'LEFTOVER_GAME' and str(game['pid']) in found['message']
        end_process(game['pid'], game['started_ms'])

        async def gone():
            return 'left_over' not in await ok(client, 'mc_status')
        await until(gone)
        assert (await ok(client, 'mc_start', profile='fake'))['game'] == 'fake-2'
    setup.run(work)
    assert setup.free()


def test_the_command_itself(tmp_path):
    async def main():
        command = StdioServerParameters(command=sys.executable, args=['-m', 'cake_minecraft_mcp', '--home', str(tmp_path)])
        async with Client(command) as client:
            status = await ok(client, 'mc_status')
            assert status['games'] == [] and str(tmp_path / 'profiles') in status['profiles_hint']
    anyio.run(main)

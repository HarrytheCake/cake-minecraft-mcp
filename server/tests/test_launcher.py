import json
import os
import shutil
import subprocess
import sys
import threading
import time
from dataclasses import replace
from pathlib import Path
from types import SimpleNamespace

import pytest

from cake_minecraft_mcp import mcp_server
from cake_minecraft_mcp.client import BridgeError
from cake_minecraft_mcp.game import GameHandle
from cake_minecraft_mcp.launcher import Launcher
from cake_minecraft_mcp.modrinth import Modrinth
from cake_minecraft_mcp.system import end_process, process_started_ms
from cake_minecraft_mcp.profile import Profile
from cake_minecraft_mcp.worldcopy import MARKER, WORLD
from fake_modrinth import FakeModrinth, jar

FAKE = Path(__file__).with_name('fake_game.py')


@pytest.fixture
def setup(tmp_path, monkeypatch):
    """Returns make(mode, folder): a launcher and a profile whose gradlew.bat starts the fake game."""
    launcher = Launcher(tmp_path / 'agent.jar', tmp_path / 'home', slot_bases=(tmp_path / 'cake', tmp_path / 'skill'),
                        stop_limit_s=1)
    (tmp_path / 'agent.jar').write_bytes(b'')

    def make(mode='', folder='project'):
        monkeypatch.setenv('FAKE_MODE', mode)
        project = tmp_path / folder
        project.mkdir(exist_ok=True)
        (project / 'gradlew.bat').write_text(f'@"{sys.executable}" "{FAKE}" %*\n')
        profile = Profile(name='fake', project=project, gradle=['gradlew.bat', '-Pa=b'], task=':x:runClient',
                          mc_version='1.20.4', loader='fabric', names='mojang', gradle_java=tmp_path / 'jdk',
                          run_dir=project / 'run', start_timeout_s=20)
        return launcher, profile

    make.root = tmp_path
    yield make
    for game in launcher.games:
        try:
            game.stop()
        except BridgeError:
            subprocess.run(['taskkill', '/T', '/F', '/PID', str(game.pid)], capture_output=True)


def slots(root):
    return sorted(p.name for base in ('cake', 'skill') if (root / base).exists() for p in (root / base).iterdir())


def code(call):
    with pytest.raises(BridgeError) as e:
        call()
    return e.value


def test_start_and_stop(setup):
    launcher, profile = setup()
    game = launcher.start(profile)
    assert game.game_id == 'fake-1'
    assert game.status()['state'] == 'title'
    assert slots(setup.root) == ['slot-1', 'slot0']
    assert game.stop() is True
    assert process_started_ms(game.pid) is None
    assert slots(setup.root) == []
    assert game.status() == {'state': 'not_running'}
    assert launcher.start(profile).game_id == 'fake-2'


@pytest.mark.parametrize('folder', ['My Pack(1) & more', 'A(1)', 'A&B', 'A^B', 'A,B;c=d', '100%'])
def test_unusual_project_paths(setup, folder):
    launcher, profile = setup(folder=folder)
    game = launcher.start(profile)
    seen = json.loads((game.folder / 'seen.json').read_text())
    assert Path(seen['cwd']) == profile.project
    assert seen['args'][1:3] == ['-Pa=b', '-I'] and seen['args'][-1] == ':x:runClient'
    assert Path(seen['args'][3]).name == 'bridge.init.gradle' and Path(seen['args'][3]).is_file()
    assert seen['env']['JAVA_HOME'] == str(profile.gradle_java)
    assert seen['env']['CAKE_MINECRAFT_MCP_TASK'] == ':x:runClient'
    assert game.stop() is True


def test_build_failure_ends_early(setup):
    launcher, profile = setup('build_failed')
    start = time.time()
    error = code(lambda: launcher.start(profile))
    assert error.code == 'BUILD_FAILED' and 'cannot find symbol' in str(error)
    assert time.time() - start < 5
    assert slots(setup.root) == []


def test_window_closed_by_hand(setup):
    launcher, profile = setup('closed_by_hand')
    game = launcher.start(profile)
    for _ in range(50):
        if game.status()['state'] == 'not_running':
            break
        time.sleep(0.1)
    assert game.status() == {'state': 'not_running'}
    assert slots(setup.root) == []


def test_frozen_game_is_ended(setup):
    launcher, profile = setup('frozen')
    game = launcher.start(profile)
    assert game.stop() is False
    assert process_started_ms(game.pid) is None
    assert slots(setup.root) == []


def test_other_process_is_never_ended(setup):
    launcher, profile = setup('wrong_start')
    error = code(lambda: launcher.start(profile))
    assert error.code == 'NOT_OUR_GAME'
    info = json.loads(next((setup.root / 'home/sessions').glob('*/game.json')).read_text())
    assert process_started_ms(info['pid']) is not None
    assert end_process(info['pid'], info['started_ms']) is False
    assert process_started_ms(info['pid']) is not None
    subprocess.run(['taskkill', '/T', '/F', '/PID', str(info['pid'])], capture_output=True)


def wait_until(condition, limit_s=10):
    end = time.monotonic() + limit_s
    while not (result := condition()):
        assert time.monotonic() < end, 'waited too long'
        time.sleep(0.05)
    return result


def free(root):
    return slots(root) == [] and not list((root / 'home').glob('locks/*'))


def test_a_foreign_process_keeps_the_run_folder(setup):
    """Its game.json names a process that isn't the one that wrote it. Whatever that is, it may still use the folder."""
    launcher, profile = setup('wrong_start')
    assert code(lambda: launcher.start(profile)).code == 'NOT_OUR_GAME'
    pid = json.loads(next((setup.root / 'home/sessions').glob('*/game.json')).read_text())['pid']
    started = process_started_ms(pid)
    try:
        assert code(lambda: launcher.start(profile)).code == 'RUN_FOLDER_IN_USE'
        launcher.tidy()
        assert not free(setup.root) and process_started_ms(pid) == started
        # the same for the next server, after this one was killed
        lock = next((setup.root / 'home/locks').iterdir())
        lock.write_text(json.dumps(json.loads(lock.read_text()) | {'pid': 4, 'started_ms': 1}))
        launcher2 = Launcher(launcher.agent_jar, launcher.home, launcher._slot_bases)
        assert code(lambda: launcher2.start(profile)).code == 'LEFTOVER_GAME'
    finally:
        end_process(pid, started)
    wait_until(lambda: launcher.tidy() or free(setup.root))
    assert setup('')[0].start(profile).stop() is True


def with_world(setup, mode=''):
    launcher, profile = setup(mode)
    template = setup.root / 'template'
    template.mkdir()
    (template / 'level.dat').write_bytes(b'level')
    return launcher, replace(profile, world=template)


def run_arguments(game):
    return json.loads(json.loads((game.folder / 'seen.json').read_text())['env']['CAKE_MINECRAFT_MCP_RUN'])


def test_a_start_with_a_world(setup):
    launcher, profile = with_world(setup)
    game = launcher.start(profile, open_world=True)
    assert game.status()['state'] == 'in_world'
    assert run_arguments(game) == {'jvm_args': [], 'args': ['--quickPlaySingleplayer', WORLD]}
    assert (profile.run_dir / 'saves' / WORLD / MARKER).exists()
    assert game.stop() is True
    assert launcher.start(profile, open_world=True).status()['state'] == 'in_world'  # again, over the old copy


def test_a_start_without_a_world_copies_nothing(setup):
    launcher, profile = with_world(setup)
    game = launcher.start(profile)
    assert game.status()['state'] == 'title' and run_arguments(game) == {'jvm_args': [], 'args': []}
    assert not (profile.run_dir / 'saves').exists()


@pytest.mark.parametrize('mode, screen', [('world_asks', 'BackupConfirmScreen'), ('world_ignored', 'TitleScreen')])
def test_a_world_that_does_not_open(setup, monkeypatch, mode, screen):
    monkeypatch.setattr('cake_minecraft_mcp.launcher.WORLD_WAIT_S', 1.5)
    launcher, profile = with_world(setup, mode)
    error = code(lambda: launcher.start(profile, open_world=True))
    assert error.code == 'WORLD_NOT_OPENED' and screen in str(error)
    assert free(setup.root)


def test_a_screen_before_the_world_may_take_its_time_if_it_changes(setup, monkeypatch):
    """Loading screens may stay as long as they want."""
    monkeypatch.setattr('cake_minecraft_mcp.launcher.WORLD_WAIT_S', 1)
    launcher, profile = with_world(setup, 'world_slow')  # the title for 0.6 s, then 2 s of loading
    assert launcher.start(profile, open_world=True).status()['state'] == 'in_world'


def test_a_world_on_a_version_nobody_knows(setup):
    launcher, profile = with_world(setup)
    assert code(lambda: launcher.start(replace(profile, mc_version='nonsense'), open_world=True)).code == 'NOT_ON_THIS_VERSION'
    assert not (setup.root / 'home').exists() and not profile.run_dir.exists()


@pytest.mark.parametrize('mode', ['', 'partly'])
def test_the_agent_opens_the_world_on_1_12(setup, mode):
    launcher, profile = with_world(setup, mode)
    profile = replace(profile, mc_version='1.12.2')
    if mode:
        assert code(lambda: launcher.start(profile, open_world=True)).code == 'NOT_ON_THIS_VERSION' and free(setup.root)
        return
    game = launcher.start(profile, open_world=True)
    assert game.status()['state'] == 'in_world' and run_arguments(game) == {'jvm_args': [], 'args': []}
    assert (game.folder / 'open_world').read_text() == 'x'  # asked once


@pytest.mark.parametrize('version', ['1.20', '1.21.1', '26.4.1'])
def test_versions_with_quick_play(version):
    from cake_minecraft_mcp.launcher import has_quick_play
    assert has_quick_play(version)
    assert not has_quick_play('1.12.2') and not has_quick_play('1.19.4')


def test_a_world_of_the_author_stops_the_start(setup):
    launcher, profile = with_world(setup)
    world = profile.run_dir / 'saves' / WORLD
    world.mkdir(parents=True)
    (world / 'level.dat').write_bytes(b'precious')
    assert code(lambda: launcher.start(profile, open_world=True)).code == 'WORLD_NOT_OURS'
    assert (world / 'level.dat').read_bytes() == b'precious'
    assert free(setup.root) and not (setup.root / 'home/sessions').exists()


def test_extra_jvm_arguments(setup):
    launcher, profile = setup()
    profile = replace(profile, allowed_jvm_args=('-Dmymod.', '-Xmx'))
    args = ['-Dmymod.text=a %PATH% & b', '-Xmx2G']
    game = launcher.start(profile, jvm_args=args)
    assert run_arguments(game) == {'jvm_args': args, 'args': []}
    seen = json.loads((game.folder / 'seen.json').read_text())
    assert not any('mymod' in part for part in seen['args'])


@pytest.mark.parametrize('allowed, args', [
    (('-Dmymod.',), ['-Dmymod.a=1', '-javaagent:evil.jar']),
    (('-Dmymod.',), ['x-Dmymod.a=1']),
    (('-Dmymod.',), ['-dmymod.a=1']),
    ((), ['-Dmymod.a=1']),
    (('-Dmymod.',), ['-Dmymod.a=1" -javaagent:evil.jar "']),  # Java would start with two arguments
    (('-Dmymod.',), ['-Dmymod.a=中文']),  # would arrive as ??
    (('-Dmymod.',), ['-Dmymod.a=1\n-javaagent:evil.jar']),
    (('-XX:',), ['-XX:OnOutOfMemoryError=evil.bat']),  # Java would run it
    (('-X',), ['-XX:OnError=evil.bat']),
    (('-XX:',), ['-XX:OnError:=evil.bat']),
    (('-XX:',), ['-XX:Flags=evil.txt']),  # a file with more arguments
    (('-XX:',), ['-XX:VMOptionsFile=evil.txt']),
])
def test_jvm_arguments_the_profile_does_not_allow(setup, allowed, args):
    launcher, profile = setup()
    error = code(lambda: launcher.start(replace(profile, allowed_jvm_args=allowed), jvm_args=args))
    assert error.code == 'JVM_ARG_REFUSED' and args[-1] in str(error)
    assert not (setup.root / 'home').exists() and not profile.run_dir.exists()


def test_a_game_that_loads_a_world_gets_time_to_save(setup):
    launcher, profile = with_world(setup, 'world_loads_long')
    launcher._save_limit_s = 4
    seen = []
    starting = threading.Thread(target=lambda: code(lambda: launcher.start(profile, created=seen.append, open_world=True)))
    starting.start()
    wait_until(lambda: seen and seen[0]._state == 'loading_world')
    assert seen[0]._close_limit_s() == 4
    seen[0].cancel.set()
    starting.join()


def ended(game):
    return wait_until(lambda: (s := game.status())['state'] not in ('title', 'in_world', 'starting') and s)


REPORT = 'crash-2026-12-28_12.00.00-client.txt'


def test_a_crash_while_running(setup):
    launcher, profile = setup()
    old = profile.run_dir / 'crash-reports/crash-2030-01-01_00.00.00-client.txt'  # a newer name, but an older file
    old.parent.mkdir(parents=True)
    old.write_text('an old crash')
    os.utime(old, (time.time() - 60,) * 2)
    game = launcher.start(profile)
    error = code(lambda: game.call('crash'))
    report = profile.run_dir / 'crash-reports' / REPORT
    assert error.code == 'GAME_CRASHED' and str(report) in str(error) and 'Ticking stand-in' in str(error)
    assert error.details == {'crash_report': str(report)}
    status = game.status()
    assert status['state'] == 'crashed' and status['crash_report'] == str(report) and status['exit_code'] == 255
    assert 'Description: Ticking stand-in' in status['first_lines']
    assert 'java.lang.IllegalStateException: \u51fa\u9519' in status['first_lines'] and len(status['first_lines']) <= 15
    assert free(setup.root)
    assert game.status() == status


def test_a_crash_without_a_report(setup):
    launcher, profile = setup()
    game = launcher.start(profile)
    error = code(lambda: game.call('crash_silently'))
    assert error.code == 'GAME_CRASHED' and 'exit code 255' in str(error) and 'no crash report' in str(error)
    status = game.status()
    assert status['state'] == 'crashed' and status['crash_report'] is None and status['exit_code'] == 255
    assert any('BUILD FAILED' in line for line in status['last_log_lines'])


def test_the_author_closes_the_game_during_a_call(setup):
    launcher, profile = setup()
    game = launcher.start(profile)
    assert code(lambda: game.call('close')).code == 'NOT_RUNNING'
    assert game.status() == {'state': 'not_running'}
    assert game.exit_code == 0 and free(setup.root)


def test_the_author_closes_the_game_and_nobody_asks(setup):
    launcher, profile = setup('closed_by_hand')
    launcher.start(profile)
    wait_until(lambda: launcher.tidy() or free(setup.root))


@pytest.mark.parametrize('mode, report', [
    ('crash_loading', 'crash-reports/crash-1-fml.txt'),
    ('crash_ready', 'crash-reports/' + REPORT),
    ('crash_window', 'crash-reports/' + REPORT),
    ('jvm_crash', 'hs_err_pid77.log'),
])
def test_a_crash_while_loading(setup, monkeypatch, mode, report):
    monkeypatch.setattr('cake_minecraft_mcp.launcher.CRASH_WINDOW_S', 1)
    launcher, profile = setup(mode)
    start = time.time()
    error = code(lambda: launcher.start(profile))
    assert error.code == 'GAME_CRASHED' and 'Ticking stand-in' in str(error)
    assert error.details == {'crash_report': str(profile.run_dir / report)}
    assert time.time() - start < 10
    assert free(setup.root)


def test_a_crash_while_loading_without_a_report(setup):
    launcher, profile = setup('crash_loading_silent')
    (profile.run_dir / 'crash-reports').mkdir(parents=True)
    old = profile.run_dir / 'crash-reports/crash-old.txt'
    old.write_text('an old crash')
    os.utime(old, (time.time() - 60,) * 2)
    error = code(lambda: launcher.start(profile))
    assert error.code == 'GAME_CRASHED' and 'non-zero exit value -1' in str(error) and error.details == {}
    assert 'ended while loading with exit code -1 ' in str(error)  # of the game, not of Gradle


def test_closed_while_loading(setup):
    launcher, profile = setup('closed_loading')
    assert code(lambda: launcher.start(profile)).code == 'GAME_ENDED_EARLY'


def test_a_crash_while_closing(setup):
    launcher, profile = setup('crash_on_stop')
    game = launcher.start(profile)
    assert game.stop() is True  # nobody had to end it
    assert game.status()['state'] == 'crashed' and game.status()['crash_report'].endswith(REPORT)


def test_a_frozen_main_thread(setup):
    """The author may have opened a world since the last answer, so it gets the time for that."""
    launcher, profile = setup('hung')
    launcher._save_limit_s = 3
    game = launcher.start(profile)
    assert ended(game) == {'state': 'not_responding'}
    assert process_started_ms(game.pid) is not None
    begin = time.monotonic()
    assert game.stop() is False
    assert 3 <= time.monotonic() - begin < 8
    assert game.status() == {'state': 'not_running'} and game.stop() is False
    assert free(setup.root)


@pytest.mark.parametrize('mode, state', [('world', 'in_world'), ('singleplayer_unknown', 'title')])
def test_a_world_gets_time_to_be_saved(setup, mode, state):
    """Also if the agent can't tell whether a world is open."""
    launcher, profile = setup(mode)  # needs 2 s, more than the 1 s of the other tests
    game = launcher.start(profile)
    assert game.status()['state'] == state
    assert game.stop() is True and game.exit_code == 0


def test_a_game_without_a_status_is_still_asked_to_close(setup):
    launcher, profile = setup('status_fails')
    game = launcher.start(profile)
    wait_until(lambda: _fails(game))
    assert game.stop() is True and game.exit_code == 0


def _fails(game):
    try:
        game.status()
    except BridgeError as e:
        return e.code == 'INTERNAL'


def test_the_time_to_save_begins_when_the_game_has_heard_it(setup):
    launcher, profile = setup('busy_then_saves')  # hears it after 1.5 s, then needs 2 s
    launcher._save_limit_s = launcher._stop_limit_s = 3
    game = launcher.start(profile)
    assert game.stop() is True and game.exit_code == 0


def test_the_time_for_a_world_has_an_end(setup):
    launcher, profile = setup('world_stuck')
    launcher._save_limit_s = 2
    game = launcher.start(profile)
    begin = time.monotonic()
    assert game.stop() is False
    assert 2 <= time.monotonic() - begin < 7


def test_a_game_with_an_unknown_state_is_not_ended_when_the_time_is_up(setup):
    """The author may already play in it."""
    launcher, profile = setup('unknown')
    begin = time.monotonic()
    game = launcher.start(replace(profile, start_timeout_s=3))
    assert time.monotonic() - begin >= 3
    assert game.phase == 'running' and game.status()['state'] == 'unknown'
    assert game.stop() is True and free(setup.root)


def test_a_cancelled_start_asks_a_game_with_an_unknown_state_to_close(setup):
    launcher, profile = setup('unknown')
    cancel, seen = threading.Event(), []
    threading.Thread(target=lambda: (wait_until(lambda: seen and seen[0].state_unknown), cancel.set()), daemon=True).start()
    assert code(lambda: launcher.start(profile, cancel, seen.append)).code == 'START_CANCELLED'
    assert (seen[0].folder / 'asked_to_stop').exists() and free(setup.root)


def test_a_cancelled_start_leaves_a_game_that_cannot_be_asked(setup):
    launcher, profile = setup('unknown_no_stop')
    cancel, seen = threading.Event(), []
    threading.Thread(target=lambda: (wait_until(lambda: seen and seen[0].state_unknown), cancel.set()), daemon=True).start()
    error = code(lambda: launcher.start(profile, cancel, seen.append))
    assert error.code == 'START_CANCELLED' and 'keeps running' in str(error)
    assert launcher.games == seen and seen[0].phase == 'running' and seen[0].running()


def test_an_unknown_state_may_become_known(setup):
    launcher, profile = setup('unknown_then_title')
    game = launcher.start(profile)
    assert game.status()['state'] == 'title' and game.stop() is True


@pytest.mark.parametrize('mode', ['no_stop', 'no_stop_unannounced'])
def test_a_version_that_cannot_be_asked_to_close(setup, mode):
    launcher, profile = setup(mode)
    launcher._stop_limit_s = launcher._save_limit_s = 30
    game = launcher.start(profile)
    begin = time.monotonic()
    error = code(game.stop)
    assert error.code == 'NOT_ON_THIS_VERSION' and 'client.stop is missing' in str(error) and 'author' in str(error)
    assert time.monotonic() - begin < 10  # waiting wouldn't help
    assert (game.folder / 'asked_to_stop').exists() == (mode == 'no_stop_unannounced')
    assert game.running() and game.status()['state'] == 'title'  # a world may be open, so it's for the author to decide
    end_process(*game.identity)
    wait_until(lambda: launcher.tidy() or free(setup.root))


def test_the_usual_time_limits(tmp_path):
    launcher = Launcher(tmp_path, tmp_path)
    assert (launcher._stop_limit_s, launcher._save_limit_s) == (20, 60)


@pytest.mark.parametrize('mode', ['gradle_hangs', 'gradle_stuck'])
def test_gradle_goes_on_after_the_game(setup, monkeypatch, mode):
    monkeypatch.setattr('cake_minecraft_mcp.game.BUILD_END_S', 1)
    monkeypatch.setattr('cake_minecraft_mcp.game.PATIENCE_S', 1 if mode == 'gradle_stuck' else 20)
    launcher, profile = setup(mode)
    game = launcher.start(profile)
    begin = time.monotonic()
    assert game.stop() is True
    assert time.monotonic() - begin < 10
    assert process_started_ms(int((game.folder / 'gradle_pid').read_text())) is None
    assert (game.folder / 'gradle_was_asked').exists() == (mode == 'gradle_hangs')
    assert game.status() == {'state': 'not_running'} and game.exit_code == 0  # of the game, not of Gradle
    assert free(setup.root)


@pytest.mark.parametrize('mode', ['slow_start', 'crash_window'])
def test_a_start_can_be_cancelled(setup, mode):
    launcher, profile = setup(mode)
    cancel, seen = threading.Event(), []

    def created(game):
        seen.append(game)
        threading.Timer(2, cancel.set).start()

    begin = time.monotonic()
    assert code(lambda: launcher.start(profile, cancel, created)).code == 'START_CANCELLED'
    assert time.monotonic() - begin < 8
    assert 'KeyboardInterrupt' in (seen[0].folder / 'gradle.log').read_text()  # asked, not killed
    assert free(setup.root) and launcher.games == []


def test_a_start_shows_how_far_it_is(setup):
    launcher, profile = setup()
    seen = []

    def created(game):
        def watch():
            while game.phase == 'starting':
                seen.append((game.status(), game.progress()))
                time.sleep(0.02)
        threading.Thread(target=watch, daemon=True).start()

    game = launcher.start(profile, created=created)
    assert game.phase == 'running'
    assert all(status == {'state': 'starting'} for status, _ in seen)
    assert any(text == 'Log: > Task :x:runClient' for _, text in seen)
    assert seen[-1][1] == 'The game is loading.'


def test_two_starts_at_once_count_the_memory_of_both(setup, monkeypatch):
    launcher, profile = setup('slow_start')
    cancel = threading.Event()
    errors = []

    def first():
        errors.append(code(lambda: launcher.start(profile, cancel)))

    thread = threading.Thread(target=first)
    thread.start()
    wait_until(lambda: list((setup.root / 'home/sessions').glob('*/seen.json')) if (setup.root / 'home/sessions').exists() else [])
    _, second = setup('', folder='second')
    monkeypatch.setattr('cake_minecraft_mcp.launcher.free_memory', lambda: 8 << 30)  # enough for one, but not for one more
    error = code(lambda: launcher.start(second))
    assert error.code == 'NOT_ENOUGH_MEMORY' and '9 GB' in str(error)
    monkeypatch.setattr('cake_minecraft_mcp.launcher.free_memory', lambda: 9 << 30)
    assert launcher.start(second).stop() is True
    cancel.set()
    thread.join(10)
    assert errors[0].code == 'START_CANCELLED'


def test_errors_of_the_agent_keep_their_code(setup):
    launcher, profile = setup('partly')
    game = launcher.start(profile)
    assert game.status()['not_available'] == [{'operation': 'screenshot', 'why': 'No name for it.'}]
    assert code(lambda: game.call('click_refused')).code == 'CLICK_REFUSED'
    assert code(lambda: game.call('garbage')).code == 'BAD_REPLY'
    assert game.status()['state'] == 'title'


def test_a_missing_project_folder_is_not_created(setup):
    launcher, profile = setup()
    shutil.rmtree(profile.project)
    error = code(lambda: launcher.start(profile))
    assert error.code == 'BAD_PROFILE' and 'project' in str(error)
    assert not profile.project.exists() and free(setup.root)


def test_a_missing_gradle(setup):
    launcher, profile = setup()
    (profile.project / 'gradlew.bat').unlink()
    error = code(lambda: launcher.start(profile))
    assert error.code == 'BAD_PROFILE' and 'gradlew.bat' in str(error) and free(setup.root)


def test_slots_of_a_killed_server_come_back_for_every_project(setup):
    """Its games are gone, so nobody will start one in their run folders just to free the slots."""
    launcher, profile = setup()
    locks = setup.root / 'home/locks'
    locks.mkdir(parents=True)
    taken = []
    for n, (cake, skill) in enumerate((('slot0', 'slot-1'), ('slot1', 'slot-2'))):
        paths = [setup.root / 'cake' / cake, setup.root / 'skill' / skill]
        for path, file in zip(paths, ('pid', 'owner.txt')):
            path.mkdir(parents=True)
            (path / file).write_text('999999')
        (locks / f'{n:016x}').write_text(json.dumps({'pid': 999999, 'started_ms': 1, 'folder': str(setup.root),
                                                     'slots': [str(p) for p in paths], 'build': [999999, 1]}))
    assert launcher.start(profile).stop() is True
    assert free(setup.root)


def test_the_lock_names_the_slots_from_the_beginning(setup, monkeypatch):
    """A server that is killed before Gradle runs would otherwise keep them for good."""
    launcher, profile = setup()
    locked, run = [], Launcher._run

    def look(self, profile, command, extra, lock, *more):
        locked.extend(json.loads(lock.read_text())['slots'])
        return run(self, profile, command, extra, lock, *more)
    monkeypatch.setattr(Launcher, '_run', look)
    launcher.start(profile)
    assert sorted(Path(p).name for p in locked) == slots(setup.root)


def test_a_lock_someone_else_took_meanwhile_stays(setup):
    """Two servers may find the same dead lock."""
    launcher, _ = setup()
    lock = setup.root / 'lock'
    dead = {'pid': 999999, 'started_ms': 1}
    lock.write_text(json.dumps(dead | {'pid': os.getpid()}))
    launcher._free(lock, dead)
    assert lock.exists()
    lock.write_text(json.dumps(dead))
    launcher._free(lock, dead)
    assert not lock.exists()


def in_games(setup, monkeypatch, mode=''):
    """What the MCP tools use, without the server around it."""
    launcher, profile = setup(mode)
    monkeypatch.setattr(mcp_server, 'load_by_name', lambda *_: profile)
    return mcp_server.Games(launcher, setup.root)


def test_a_cancel_just_after_the_game_is_ready(setup, monkeypatch):
    """Describing a busy game takes seconds, and the caller may be gone after that."""
    games, cancel = in_games(setup, monkeypatch), threading.Event()
    describe = games._describe

    def slowly(game):
        about = describe(game)
        cancel.set()
        return about
    games._describe = slowly
    assert code(lambda: games.start('fake', None, cancel, lambda game: None)).code == 'START_CANCELLED'
    assert free(setup.root)


def test_a_crash_is_not_told_as_a_cancelled_start(setup, monkeypatch):
    games, seen, failed = in_games(setup, monkeypatch, 'crash_window'), [], []
    start = threading.Thread(target=lambda: failed.append(
        code(lambda: games.start('fake', None, threading.Event(), seen.append)).code))
    start.start()
    wait_until(lambda: seen and seen[0].crash_report())
    result = games.stop(None)
    start.join()
    assert result['result'] == 'had_already_ended' and result['state'] == 'crashed' and failed


def test_a_start_that_turns_out_foreign_was_not_cancelled(setup, monkeypatch):
    games = in_games(setup, monkeypatch)
    game = SimpleNamespace(game_id='fake-1', phase='starting')
    game.cancel = SimpleNamespace(set=lambda: setattr(game, 'phase', 'foreign'))
    games._games.append(game)
    assert code(lambda: games.stop('fake-1')).code == 'NOT_OUR_GAME'


def test_token_not_visible(setup):
    launcher, profile = setup()
    game = launcher.start(profile)
    token = json.loads((game.folder / 'session.json').read_text())['token']
    assert len(token) == 64
    seen = (game.folder / 'seen.json').read_text()
    assert token not in seen
    assert token not in repr(game) and token not in str(vars(game).values())
    assert token not in str(code(lambda: game.call('refuse')))
    assert token not in (game.folder / 'gradle.log').read_text()


def test_error_from_the_game(setup):
    launcher, profile = setup()
    error = code(lambda: launcher.start(profile).call('refuse'))
    assert error.code == 'NOT_IN_WORLD' and str(error) == 'NOT_IN_WORLD: Open a world first.'


def test_two_games_same_run_folder(setup):
    launcher, profile = setup()
    launcher.start(profile)
    assert code(lambda: launcher.start(profile)).code == 'RUN_FOLDER_IN_USE'
    assert slots(setup.root) == ['slot-1', 'slot0']


def test_third_game(setup):
    for name in ('a', 'b'):
        launcher, profile = setup(folder=name)
        launcher.start(profile)
    assert slots(setup.root) == ['slot-1', 'slot-2', 'slot0', 'slot1']
    launcher, profile = setup(folder='c')
    assert code(lambda: launcher.start(profile)).code == 'NO_FREE_SLOT'
    assert slots(setup.root) == ['slot-1', 'slot-2', 'slot0', 'slot1']


def test_respects_slots_of_others(setup):
    for path in ('cake/slot0', 'skill/slot-1', 'skill/slot-2'):
        (setup.root / path).mkdir(parents=True)
    launcher, profile = setup()
    assert code(lambda: launcher.start(profile)).code == 'NO_FREE_SLOT'
    assert slots(setup.root) == ['slot-1', 'slot-2', 'slot0']


def test_slots_name_their_owner(setup):
    launcher, profile = setup()
    launcher.start(profile)
    assert (setup.root / 'cake/slot0/pid').read_text() == str(os.getpid())
    assert (setup.root / 'skill/slot-1/owner.txt').read_text().split() == ['runner', str(os.getpid())]


def test_too_little_memory(setup, monkeypatch):
    launcher, profile = setup()
    monkeypatch.setattr('cake_minecraft_mcp.launcher.free_memory', lambda: (6 << 30) - 1)
    error = code(lambda: launcher.start(profile))
    assert error.code == 'NOT_ENOUGH_MEMORY' and '6 GB' in str(error)
    assert slots(setup.root) == [] and not profile.run_dir.exists()
    monkeypatch.setattr('cake_minecraft_mcp.launcher.free_memory', lambda: 6 << 30)
    assert launcher.start(profile).stop() is True


def test_free_memory_is_plausible():
    from cake_minecraft_mcp.system import free_memory
    assert 100 << 20 < free_memory() < 4 << 40


def test_a_path_cmd_would_change_is_refused(setup):
    launcher, profile = setup(folder='100%PATH%')
    assert code(lambda: launcher.start(profile)).code == 'BAD_PROFILE'
    assert slots(setup.root) == []


def test_the_agents_own_error_ends_the_start(setup):
    launcher, profile = setup('agent_off')
    start = time.time()
    error = code(lambda: launcher.start(profile))
    assert str(error) == 'NOT_ON_THIS_VERSION: There is no names file.'
    assert time.time() - start < 5
    info = json.loads(next((setup.root / 'home/sessions').glob('*/error.json')).read_text())
    assert process_started_ms(info['pid']) is None
    assert slots(setup.root) == []


SERVER = """
import sys, time
from pathlib import Path
import cake_minecraft_mcp.launcher
from test_launcher import *
cake_minecraft_mcp.launcher.free_memory = lambda: 32 << 30
root, project = map(Path, sys.argv[1:])
Launcher(root / 'agent.jar', root / 'home', slot_bases=(root / 'cake', root / 'skill')).start(Profile(
    name='fake', project=project, gradle=['gradlew.bat'], task=':runClient', mc_version='1.20.4', loader='fabric',
    names='mojang', gradle_java=root / 'jdk', run_dir=project / 'run'))
print('started', flush=True)
time.sleep(60)
"""


def test_a_game_left_over_from_a_killed_server(setup):
    launcher, profile = setup()
    server = subprocess.Popen([sys.executable, '-c', SERVER, str(setup.root), str(profile.project)],
                              cwd=Path(__file__).parent, stdout=subprocess.PIPE, text=True)
    assert server.stdout.readline() == 'started\n'
    owner = json.loads(next((setup.root / 'home/locks').iterdir()).read_text())
    server.kill()
    wait_until(lambda: process_started_ms(owner['pid']) != owner['started_ms'])  # python.exe of a venv only starts the real one
    game = json.loads(next((setup.root / 'home/sessions').glob('*/game.json')).read_text())
    options = profile.run_dir / 'options.txt'
    options.write_text('changed by the running game\n')
    try:
        error = code(lambda: launcher.start(profile))
        assert error.code == 'LEFTOVER_GAME' and str(game['pid']) in str(error)
        assert options.read_text() == 'changed by the running game\n'
        assert process_started_ms(game['pid']) is not None  # it's for the author to decide
        assert launcher.left_over() == [{'game': 'fake-1', 'process': game['pid']}]
    finally:
        end_process(game['pid'], game['started_ms'])
    for _ in range(50):  # until its gradlew.bat has ended too
        try:
            again = launcher.start(profile)
            break
        except BridgeError as e:
            assert e.code == 'LEFTOVER_GAME'
            time.sleep(0.1)
    assert slots(setup.root) == ['slot-1', 'slot0']  # the killed server's slots are free again
    assert launcher.left_over() == []
    assert again.stop() is True


def test_an_interrupted_stop_frees_everything(setup, monkeypatch):
    launcher, profile = setup()
    game = launcher.start(profile)

    def ctrl_c(timeout=None):
        raise KeyboardInterrupt

    monkeypatch.setattr(game._build, 'wait', ctrl_c)
    with pytest.raises(KeyboardInterrupt):
        game.stop()
    assert slots(setup.root) == [] and not list((setup.root / 'home/locks').iterdir())


def test_a_slot_someone_else_removed(setup):
    launcher, profile = setup()
    game = launcher.start(profile)
    shutil.rmtree(setup.root / 'cake/slot0')
    assert game.stop() is True
    assert slots(setup.root) == [] and not list((setup.root / 'home/locks').iterdir())


def test_a_slot_that_cannot_be_marked_is_freed(setup, monkeypatch):
    launcher, profile = setup()

    def full_disk(*args, **kwargs):
        raise OSError('disk full')

    monkeypatch.setattr(Path, 'write_text', full_disk)
    with pytest.raises(OSError):
        launcher.start(profile)
    assert slots(setup.root) == []


@pytest.mark.parametrize('quiet', [True, False])
def test_a_quiet_start_sends_the_window_back(setup, monkeypatch, quiet):
    calls = []
    monkeypatch.setattr('cake_minecraft_mcp.launcher.send_new_windows_back', lambda pid, started_ms, seen: calls.append((pid, started_ms)))
    launcher, profile = setup()
    game = launcher.start(replace(profile, quiet_start=quiet))
    assert set(calls) == ({tuple(game.identity)} if quiet else set())


def test_a_busy_game_does_not_keep_its_window_in_front(setup, monkeypatch):
    """While it loads, a game may need seconds for one answer."""
    calls = []
    monkeypatch.setattr('cake_minecraft_mcp.launcher.send_new_windows_back', lambda *args: calls.append(time.monotonic()))
    ask = GameHandle.ask_status

    def slowly(self, *args):
        time.sleep(1)
        return ask(self, *args)
    monkeypatch.setattr(GameHandle, 'ask_status', slowly)
    launcher, profile = setup()
    launcher.start(profile)
    assert max(b - a for a, b in zip(calls, calls[1:])) < 0.5
    time.sleep(0.2)
    count = len(calls)
    time.sleep(0.3)
    assert len(calls) == count, 'still moves windows after the start'


@pytest.fixture
def with_mods(setup):
    """make(mode): a launcher, a profile that allows mods, and the stand-in for Modrinth."""
    def make(mode=''):
        launcher, profile = setup(mode)
        web = FakeModrinth()
        web.add('library', '2', content=jar('library', needs='>=0.19'))
        web.add('mod', '1', ['library'])
        launcher.modrinth = Modrinth(setup.root / 'kept', web.read)
        return launcher, replace(profile, allow_mods=True), web
    return make


def mods_in(run_dir):
    return sorted(path.name for path in (run_dir / 'mods').iterdir()) if (run_dir / 'mods').exists() else []


def test_mods_are_there_for_one_start(with_mods):
    launcher, profile, _ = with_mods()
    (profile.run_dir / 'mods').mkdir(parents=True)
    (profile.run_dir / 'mods/mine.jar').write_bytes(b'')
    game = launcher.start(profile, mods=['mod'])
    assert mods_in(profile.run_dir) == ['library-2.jar', 'mine.jar', 'mod-1.jar']
    assert game.added == {'mods': [{'mod': 'mod', 'version': '1'}, {'mod': 'library', 'version': '2', 'needed_by': 'mod'}],
                          'loader': {'name': 'fabricloader', 'at_least': '0.19.3', 'needed_by': 'library-2.jar'}}
    seen = json.loads((game.folder / 'seen.json').read_text())['env']
    assert json.loads(seen['CAKE_MINECRAFT_MCP_LOADER'])['at_least'] == '0.19.3'
    game.stop()
    assert mods_in(profile.run_dir) == ['mine.jar']
    game = launcher.start(profile)
    assert game.added == {} and json.loads((game.folder / 'seen.json').read_text())['env'].get('CAKE_MINECRAFT_MCP_LOADER', '') == ''


def test_a_copy_has_mods_of_its_own(with_mods, setup):
    launcher, profile, _ = with_mods()
    launcher.start(profile).stop()
    game = launcher.start(profile, copy=1, mods=['library'])
    assert mods_in(game.profile.run_dir) == ['library-2.jar'] and mods_in(profile.run_dir) == []
    game.stop()
    assert mods_in(game.profile.run_dir) == []


def test_a_recorded_start_with_an_old_loader(with_mods, setup):
    launcher, profile, _ = with_mods()
    launcher.start(profile).stop()
    record = setup.root / 'home/commands/fake.json'
    old = setup.root / 'fabric-loader-0.18.6.jar'
    old.write_bytes(b'')
    data = json.loads(record.read_text(encoding='utf-8'))
    record.write_text(json.dumps(data | {'class_path': data['class_path'] + os.pathsep + str(old)}), encoding='utf-8')
    error = code(lambda: launcher.start(profile, without_gradle=True, mods=['mod']))
    assert error.code == 'LOADER_TOO_OLD' and 'fabricloader 0.19.3 or newer, and this start has 0.18.6' in error.message
    assert mods_in(profile.run_dir) == [] and slots(setup.root) == [] and not list((setup.root / 'home/locks').iterdir())


def test_mods_only_where_the_author_allows_them(setup):
    launcher, profile = setup()
    error = code(lambda: launcher.start(profile, mods=['mod']))
    assert error.code == 'MODS_NOT_ALLOWED' and 'allow_mods = true' in error.message
    error = code(lambda: launcher.start(replace(profile, allow_mods=True, mc_version='1.20.1', loader='forge'), mods=['mod']))
    assert error.code == 'MODS_NOT_ON_THIS_VERSION'
    assert not (setup.root / 'home/sessions').exists()


@pytest.mark.parametrize('mode', ['mods_refused', 'mods_refused_at_once'])
def test_the_loader_refuses_mods(with_mods, setup, mode):
    launcher, profile, _ = with_mods(mode)
    begin = time.monotonic()
    error = code(lambda: launcher.start(profile, mods=['mod']))
    assert error.code == 'MODS_REFUSED' and error.message.endswith('The loader says:\n- Install mezz_config, any version.'), error
    assert time.monotonic() - begin < 15
    assert mods_in(profile.run_dir) == [] and slots(setup.root) == []


def test_a_refusal_names_what_modrinth_does_not_have(with_mods):
    launcher, profile, web = with_mods('mods_refused')
    web.add('other', '1', ['curse-only.jar'])
    error = code(lambda: launcher.start(profile, mods=['other']))
    assert error.message.endswith('Not found on Modrinth: curse-only.jar, which other needs. It is not on Modrinth.')


def test_a_wrong_mod_starts_nothing(with_mods, setup):
    launcher, profile, web = with_mods()
    assert code(lambda: launcher.start(profile, mods=['nothing'])).code == 'MOD_NOT_FOUND'
    web.offline = True
    assert code(lambda: launcher.start(profile, mods=['mod'])).code == 'MODRINTH_NOT_REACHED'
    assert not (setup.root / 'home/sessions').exists() and slots(setup.root) == []


def test_mods_of_a_killed_server_go_at_the_next_start(with_mods):
    launcher, profile, _ = with_mods()
    from cake_minecraft_mcp.modsfolder import install
    found = launcher.modrinth.find(['mod'], '1.20.4', 'fabric', threading.Event())
    install(profile.run_dir, found.files, launcher.modrinth.fetch(found.files, threading.Event()), 'fabric')
    launcher.start(profile)
    assert mods_in(profile.run_dir) == []

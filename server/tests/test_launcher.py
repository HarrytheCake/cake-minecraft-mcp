import json
import os
import subprocess
import sys
import time
from pathlib import Path

import pytest

from mc_dev_bridge.client import BridgeError
from mc_dev_bridge.launcher import Launcher
from mc_dev_bridge.process import end_process, process_started_ms
from mc_dev_bridge.profile import Profile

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


def test_project_path_with_spaces_and_brackets(setup):
    launcher, profile = setup(folder='My Pack(1) & more')
    game = launcher.start(profile)
    seen = json.loads((game.folder / 'seen.json').read_text())
    assert Path(seen['cwd']) == profile.project
    assert seen['args'][1:3] == ['-Pa=b', '-I'] and seen['args'][-1] == ':x:runClient'
    assert Path(seen['args'][3]).name == 'bridge.init.gradle' and Path(seen['args'][3]).is_file()
    assert seen['env']['JAVA_HOME'] == str(profile.gradle_java)
    assert seen['env']['MC_DEV_BRIDGE_TASK'] == ':x:runClient'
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
    monkeypatch.setattr('mc_dev_bridge.launcher.free_memory', lambda: (6 << 30) - 1)
    error = code(lambda: launcher.start(profile))
    assert error.code == 'NOT_ENOUGH_MEMORY' and '6 GB' in str(error)
    assert slots(setup.root) == [] and not profile.run_dir.exists()
    monkeypatch.setattr('mc_dev_bridge.launcher.free_memory', lambda: 6 << 30)
    assert launcher.start(profile).stop() is True


def test_free_memory_is_plausible():
    from mc_dev_bridge.process import free_memory
    assert 100 << 20 < free_memory() < 4 << 40

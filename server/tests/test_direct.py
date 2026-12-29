"""Starts without Gradle, several run folders of one project, and more than two games."""
import json
import os
import shutil
import subprocess
import sys
import threading
import time
from dataclasses import replace
from pathlib import Path

import pytest
from test_launcher import code, setup, slots, wait_until  # noqa: F401

from cake_minecraft_mcp import launcher as launcher_module
from cake_minecraft_mcp.launcher import Launcher
from cake_minecraft_mcp.system import end_process


@pytest.fixture
def recorded(setup):  # noqa: F811
    """A project that was started and closed once with Gradle."""
    launcher, profile = setup()
    (profile.run_dir / 'config').mkdir(parents=True)
    (profile.run_dir / 'config/fake.toml').write_text('a = 1')
    (profile.run_dir / 'saves/mine').mkdir(parents=True)
    (setup.root / 'template').mkdir()
    (setup.root / 'template/level.dat').write_bytes(b'level')
    profile = replace(profile, world=setup.root / 'template', allowed_jvm_args=('-Xmx',))
    launcher.start(profile, jvm_args=['-Xmx1G'], open_world=True).stop()
    return launcher, profile


def seen(game):
    return json.loads((game.folder / 'seen.json').read_text())


def test_starts_with_the_last_command_and_its_own_arguments(recorded):
    launcher, profile = recorded
    game = launcher.start(profile, without_gradle=True, jvm_args=['-Xmx2G'], open_world=True)
    args = seen(game)['args'][1:]
    assert args == [f'-Dlog={profile.run_dir}\\log.xml', f'-javaagent:{launcher.agent_jar}={game.folder.resolve()}', '-Xmx2G',
                    'fake.Main', '--own', '--quickPlaySingleplayer', 'cake-minecraft-mcp']
    env = seen(game)['env']
    assert env['CLASSPATH'].endswith('fake_game.py') and env['MOD_CLASSES'] == 'main'  # a class path may be too long for a command
    assert Path(seen(game)['cwd']) == profile.run_dir
    assert game.status()['state'] == 'in_world'
    assert game.stop() is True and game.exit_code == 0


def test_each_copy_has_its_own_run_folder(recorded, setup):  # noqa: F811
    launcher, profile = recorded
    one, two = (launcher.start(profile, copy=n, open_world=n == 2) for n in (1, 2))
    home = setup.root / 'home/copies'
    assert [game.profile.run_dir for game in (one, two)] == [home / 'fake-1', home / 'fake-2']
    assert [Path(seen(game)['cwd']) for game in (one, two)] == [home / 'fake-1', home / 'fake-2']
    assert seen(one)['args'][1] == f'-Dlog={home / "fake-1"}\\log.xml'
    assert (home / 'fake-1/config/fake.toml').read_text() == 'a = 1'
    assert not (home / 'fake-1/saves').exists()  # the author's worlds stay where they are
    assert [p.name for p in (home / 'fake-2/saves').iterdir()] == ['cake-minecraft-mcp']
    assert (one.status()['state'], two.status()['state']) == ('title', 'in_world')
    assert code(lambda: launcher.start(profile, copy=1)).code == 'RUN_FOLDER_IN_USE'
    one.stop()
    (home / 'fake-1/config/fake.toml').write_text('a = 2')
    launcher.start(profile, copy=1)
    assert (home / 'fake-1/config/fake.toml').read_text() == 'a = 2'  # copied only once


@pytest.mark.parametrize('what', [{'project': 'other'}, {'gradle': ['gradlew.bat', '-Pa=c']}, {'mc_version': '1.21.1'}, {'loader': 'neoforge'},
                                  {'names': 'mcp'}, {'run_dir': 'other/run'}])
def test_a_profile_that_means_something_else_now(recorded, setup, what):  # noqa: F811
    """The old build would run under the new name."""
    launcher, profile = recorded
    launcher.start(profile, copy=1).stop()
    (setup.root / 'other').mkdir()
    changed = replace(profile, **{key: setup.root / value if key in ('project', 'run_dir') else value for key, value in what.items()})
    for how in ({'without_gradle': True}, {'copy': 1}, {'copy': 2}):
        error = code(lambda: launcher.start(changed, **how))
        assert error.code == 'NO_RECORDED_START' and next(iter(what)) in error.message, error


def test_a_copy_of_something_else_is_not_used(recorded, setup):  # noqa: F811
    launcher, profile = recorded
    launcher.start(profile, copy=1).stop()
    changed = replace(profile, mc_version='1.21.1')
    launcher.start(changed).stop()  # so its command is recorded
    error = code(lambda: launcher.start(changed, copy=1))
    assert error.code == 'COPY_OF_SOMETHING_ELSE' and '1.20.4' in error.message and 'fake-1' in error.message
    launcher.start(changed, copy=2).stop()
    assert slots(setup.root) == []


def test_a_copy_has_every_folder_of_the_mods(recorded):
    launcher, profile = recorded
    for folder in ('kubejs/assets/m/textures/screenshots', 'config/backups', 'config/m/logs', 'logs', 'screenshots'):
        (profile.run_dir / folder).mkdir(parents=True, exist_ok=True)
        (profile.run_dir / folder / 'a.txt').write_text('a')
    game = launcher.start(profile, copy=1)
    copied = {path.parent.relative_to(game.profile.run_dir).as_posix() for path in game.profile.run_dir.rglob('a.txt')}
    assert copied == {'kubejs/assets/m/textures/screenshots', 'config/backups', 'config/m/logs'}


def test_a_start_can_be_cancelled_while_its_run_folder_is_copied(recorded, setup, monkeypatch):  # noqa: F811
    launcher, profile = recorded
    cancel = threading.Event()
    created = []
    for n in range(5):
        (profile.run_dir / f'config/{n}.toml').write_text('a')
    copied, copy = [], shutil.copy2

    def slow(source, to, **more):
        copied.append(source)
        cancel.set()
        return copy(source, to, **more)
    monkeypatch.setattr(shutil, 'copy2', slow)
    assert code(lambda: launcher.start(profile, cancel, created.append, copy=1)).code == 'START_CANCELLED'
    assert len(copied) == 1 and not created and slots(setup.root) == []
    monkeypatch.undo()
    launcher.start(profile, copy=1).stop()  # half a copy isn't used
    assert len(list((setup.root / 'home/copies/fake-1/config').iterdir())) == 6


def test_slots_stay_while_a_game_of_a_killed_server_runs(recorded, setup):  # noqa: F811
    launcher, profile = recorded
    script = setup.root / 'server.py'
    script.write_text(f'''
import json, os
from pathlib import Path
from cake_minecraft_mcp.launcher import Launcher
from cake_minecraft_mcp.profile import Profile
root = Path({str(setup.root)!r})
launcher = Launcher(root / 'agent.jar', root / 'home', slot_bases=(root / 'cake', root / 'skill'), stop_limit_s=1, max_games=3)
profile = Profile(name='fake', project=root / 'project', gradle=['gradlew.bat', '-Pa=b'], task=':x:runClient', mc_version='1.20.4', loader='fabric',
                  names='mojang', gradle_java=root / 'jdk', run_dir=root / 'project/run', start_timeout_s=20)
games = [launcher.start(profile, copy=n) for n in (1, 2, 3)]
(root / 'games').write_text(json.dumps([game.identity for game in games]))
os._exit(1)
''')
    subprocess.run([sys.executable, str(script)], timeout=60)
    games = json.loads((setup.root / 'games').read_text())
    try:
        end_process(*games[0])
        error = code(lambda: launcher.start(profile, copy=4))
        assert error.code == 'NO_FREE_SLOT' and str(games[1][0]) in error.message
        assert len(slots(setup.root)) == 4
    finally:
        for game in games[1:]:
            end_process(*game)
    end = time.monotonic() + 10
    while launcher.left_over() and time.monotonic() < end:  # the process that started the game ends a moment later
        time.sleep(0.05)
    launcher.start(profile, copy=4).stop()
    assert slots(setup.root) == []


def test_needs_a_normal_start_first(setup, monkeypatch):  # noqa: F811
    launcher, profile = setup()
    assert code(lambda: launcher.start(profile, without_gradle=True)).code == 'NO_RECORDED_START'
    launcher.start(profile).stop()
    record = setup.root / 'home/commands/fake.json'
    good = record.read_text()
    for old, new in (('java_args', 'args'), (':x:runClient', ':y:runClient')):  # damaged, or the profile has another task now
        record.write_text(good.replace(old, new, 1))
        assert code(lambda: launcher.start(profile, copy=1)).code == 'NO_RECORDED_START'
    data = json.loads(good)
    data['class_path'] += f';{setup.root / "gone.jar"}'
    record.write_text(json.dumps(data))
    error = code(lambda: launcher.start(profile, copy=1))
    assert error.code == 'NO_RECORDED_START' and 'gone.jar' in error.message
    deep = setup.root / ('a' * 120) / ('b' * 120)  # too long for most programs on Windows, but not for Java
    os.makedirs('\\\\?\\' + str(deep))
    record.write_text(json.dumps(json.loads(good) | {'class_path': str(deep)}))
    launcher.start(profile, copy=1).stop()
    os.rmdir('\\\\?\\' + str(deep))
    assert slots(setup.root) == [] and not list((setup.root / 'home').glob('locks/*'))


@pytest.mark.parametrize('mode', ['bad_exit', 'crash_loading_silent', 'crash_loading'])
def test_a_crash_is_seen_without_gradle_too(recorded, monkeypatch, mode):
    launcher, profile = recorded
    monkeypatch.setenv('FAKE_MODE', mode)
    if mode == 'bad_exit':
        game = launcher.start(profile, copy=1)
        game.stop()
        assert game.status()['state'] == 'crashed' and game.exit_code == 3
    else:
        assert code(lambda: launcher.start(profile, copy=1)).code == 'GAME_CRASHED'


def test_needs_less_memory(recorded, monkeypatch):
    launcher, profile = recorded
    monkeypatch.setattr(launcher_module, 'free_memory', lambda: int(4.5 * (1 << 30)))
    assert '6 GB' in code(lambda: launcher.start(profile)).message
    launcher.start(profile, without_gradle=True)
    monkeypatch.setattr(launcher_module, 'free_memory', lambda: int(3.9 * (1 << 30)))
    assert '4 GB' in code(lambda: launcher.start(profile, copy=1)).message


@pytest.mark.parametrize('version, heap, needed', [
    ('1.12.2', '-Xmx320M', '3.31 GB'),  # 2.5 GB for the author, 0.31 GB heap, 0.5 GB for the rest of the game
    ('1.20.4', '-Xmx256m', '3.75 GB'),
    ('1.20.4', '-Xmx8G', '4 GB'),  # never more than before
    ('1.20.4', '-Xmx1048576k', '4 GB'),
])
def test_a_small_game_needs_what_its_heap_says(recorded, setup, monkeypatch, version, heap, needed):  # noqa: F811
    launcher, profile = recorded
    profile = replace(profile, mc_version=version)
    path = setup.root / 'home/commands/fake.json'
    data = json.loads(path.read_text(encoding='utf-8'))
    path.write_text(json.dumps(data | {'about': json.dumps(json.loads(data['about']) | {'mc_version': version})}), encoding='utf-8')
    monkeypatch.setattr(launcher_module, 'free_memory', lambda: 1 << 30)
    message = code(lambda: launcher.start(profile, copy=1, jvm_args=['-Xmx1G', heap])).message
    assert f'a game needs {needed}.' in message


def test_games_that_load_count_with_their_own_size(recorded, monkeypatch):
    launcher, profile = recorded
    many = Launcher(launcher.agent_jar, launcher.home, launcher._slot_bases, stop_limit_s=1, max_games=3)
    seen_while_loading, wait = [], many._wait_until_ready

    def second_start(*args):
        monkeypatch.setattr(launcher_module, 'free_memory', lambda: 1 << 30)
        seen_while_loading.append(code(lambda: many.start(profile, copy=2, jvm_args=['-Xmx512M'])).message)
        seen_while_loading.append(code(lambda: many.start(profile)).message)
        monkeypatch.setattr(launcher_module, 'free_memory', lambda: 32 << 30)
        return wait(*args)
    monkeypatch.setattr(many, '_wait_until_ready', second_start)
    many.start(profile, copy=1, jvm_args=['-Xmx512M']).stop()
    assert 'needs 5.5 GB while others are loading' in seen_while_loading[0]  # 4 for itself, 1.5 for the first
    assert 'needs 7.5 GB while others are loading' in seen_while_loading[1]  # 6 with Gradle
    assert many._loading == 0


def test_more_than_two_games_hold_all_slots_until_the_last_is_gone(recorded, setup):  # noqa: F811
    launcher, profile = recorded
    many = Launcher(launcher.agent_jar, launcher.home, launcher._slot_bases, stop_limit_s=1, max_games=3)
    games = []
    try:
        for n in (1, 2, 3):
            games.append(many.start(profile, copy=n))
            assert slots(setup.root) == ['slot-1', 'slot-2', 'slot0', 'slot1']  # from the first on: no other tool may start one
        error = code(lambda: many.start(profile, copy=4))
        assert error.code == 'NO_FREE_SLOT' and 'three' not in error.message and '3' in error.message
        games.pop().stop()
        assert len(slots(setup.root)) == 4
        games.append(many.start(profile, copy=4))
    finally:
        for game in games:
            game.stop()
    assert slots(setup.root) == []


def test_more_games_need_both_slots(recorded, setup):  # noqa: F811
    launcher, profile = recorded
    launcher.start(profile, copy=1)
    many = Launcher(launcher.agent_jar, launcher.home, launcher._slot_bases, stop_limit_s=1, max_games=12)
    error = code(lambda: many.start(profile, copy=2))
    assert error.code == 'NO_FREE_SLOT' and 'Two dev clients' not in error.message and '--max-games' in error.message
    assert len(slots(setup.root)) == 2  # only the first game's

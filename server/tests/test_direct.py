"""Starts without Gradle, several run folders of one project, and more than two games."""
import json
import os
from dataclasses import replace
from pathlib import Path

import pytest
from test_launcher import code, setup, slots, wait_until  # noqa: F401

from cake_minecraft_mcp import launcher as launcher_module
from cake_minecraft_mcp.launcher import Launcher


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
    assert code(lambda: many.start(profile, copy=2)).code == 'NO_FREE_SLOT'
    assert len(slots(setup.root)) == 2  # only the first game's

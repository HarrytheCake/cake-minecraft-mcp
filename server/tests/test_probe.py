import os
import subprocess
import sys
from pathlib import Path

import pytest

from cake_minecraft_mcp import probe
from cake_minecraft_mcp.client import BridgeError
from cake_minecraft_mcp.launcher import GameHandle

FAKE = Path(__file__).with_name('fake_game.py')


def run(tmp_path, monkeypatch, capsys, mode, *extra, names=('fake',)):
    monkeypatch.setenv('FAKE_MODE', mode)
    monkeypatch.setattr('cake_minecraft_mcp.slots.default_bases', lambda: (tmp_path / 'cake', tmp_path / 'skill'))
    (tmp_path / 'agent.jar').write_bytes(b'')
    profiles = []
    for name in names:
        project = tmp_path / f'project-{name}'
        project.mkdir()
        (project / 'gradlew.bat').write_text(f'@"{sys.executable}" "{FAKE}" %*\n')
        profile = tmp_path / f'{name}.toml'
        profile.write_text(f"project = '{project}'\ngradle = ['gradlew.bat']\ntask = ':runClient'\nmc_version = '1.20.4'\n"
                           "loader = 'fabric'\nnames = 'mojang'\ngradle_java = 'jdk'\nrun_dir = 'run'\n"
                           "probe_click = [163, 202]\nprobe_screen = 'OptionsScreen'\n")
        profiles.append(str(profile))
    result = probe.main([*profiles, '--agent', str(tmp_path / 'agent.jar'), '--home', str(tmp_path / 'home'), *extra])
    return result, capsys.readouterr().out


def test_pass(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, '', '--checks', 'status')
    assert result == 0
    assert 'PASS fake status' in out and 'PASS fake stop' in out and 'FAIL' not in out


def test_build_failure(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, 'build_failed', '--checks', 'status')
    assert result == 1
    assert 'FAIL fake start' in out and 'BUILD_FAILED' in out and 'PASS' not in out


def test_game_that_had_to_be_ended(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, 'frozen', '--checks', 'status', '--stop-limit', '1')
    assert result == 1
    assert 'FAIL fake stop' in out


def test_click(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, '', '--checks', 'status,click')
    assert result == 0
    assert 'PASS fake click' in out


def test_click_without_effect(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, 'dead_mouse', '--checks', 'click')
    assert result == 1
    assert 'FAIL fake click' in out and 'TitleScreen' in out


def test_click_that_opens_a_screen_too_early(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, 'jumpy', '--checks', 'click')
    assert result == 1
    assert 'FAIL fake click' in out


def test_screenshot(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, '', '--checks', 'status,click,screenshot', '--out', str(tmp_path / 'out'))
    assert result == 0
    assert 'PASS fake screenshot' in out and 'PASS fake click' in out
    assert sorted(p.name for p in (tmp_path / 'out').iterdir()) == ['fake-1-1-before.png', 'fake-1-2-after.png']


def test_screenshot_that_does_not_change(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, 'same_picture', '--checks', 'screenshot')
    assert result == 1
    assert 'FAIL fake screenshot' in out and 'same' in out


def test_screenshot_of_the_wrong_size(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, 'wrong_size', '--checks', 'screenshot')
    assert result == 1
    assert 'FAIL fake screenshot' in out and '4x2' in out


def test_two_games(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, '', '--checks', 'status,screenshot', names=('left', 'right'))
    assert result == 0, out
    for name in ('left', 'right'):
        for check in ('start', 'status', 'click', 'screenshot', 'stop'):
            assert f'PASS {name} {check}' in out
    assert not list((tmp_path / 'home' / 'locks').iterdir())
    assert not list((tmp_path / 'cake').rglob('pid')) and not list((tmp_path / 'skill').rglob('owner.txt'))


def test_a_click_that_reaches_the_other_game(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, 'crosstalk', '--checks', 'click', names=('left', 'right'))
    assert result == 1
    assert 'changed the screen of' in out


def test_the_second_game_fails_to_start(tmp_path, monkeypatch, capsys):
    """The first game must still be stopped."""
    free = iter([32 << 30, 2 << 30])
    monkeypatch.setattr('cake_minecraft_mcp.launcher.free_memory', lambda: next(free))
    result, out = run(tmp_path, monkeypatch, capsys, '', '--checks', 'status', names=('left', 'right'))
    assert result == 1
    assert 'PASS left stop' in out and 'FAIL right start' in out and 'NOT_ENOUGH_MEMORY' in out
    assert not list((tmp_path / 'home' / 'locks').iterdir())


def test_three_games_are_refused(tmp_path, monkeypatch, capsys):
    try:
        run(tmp_path, monkeypatch, capsys, '', names=('a', 'b', 'c'))
        assert False
    except SystemExit as e:
        assert e.code == 2


def test_a_crash_is_never_a_clean_stop(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, 'crash', '--checks', 'click')
    assert result == 1
    assert 'PASS fake click' in out and 'FAIL fake stop' in out


def test_a_crash_while_closing_is_a_failure(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, 'crash_on_stop', '--checks', 'status')
    assert result == 1
    assert 'FAIL fake stop' in out


def test_an_error_code_at_the_end_is_a_failure(tmp_path, monkeypatch, capsys):
    result, out = run(tmp_path, monkeypatch, capsys, 'bad_exit', '--checks', 'status')
    assert result == 1
    assert 'FAIL fake stop' in out and 'exit code' in out


@pytest.mark.parametrize('problem', [BridgeError('STOP_FAILED', 'no'), KeyboardInterrupt()])
def test_every_game_is_stopped_even_if_one_stop_fails(tmp_path, monkeypatch, capsys, problem):
    real, seen = GameHandle.stop, []

    def stop(game):
        seen.append(game.game_id)
        real(game)
        if len(seen) == 1:
            raise problem
        return True

    monkeypatch.setattr(GameHandle, 'stop', stop)
    try:
        assert run(tmp_path, monkeypatch, capsys, '', '--checks', 'status', names=('left', 'right'))[0] == 1
    except KeyboardInterrupt:
        assert isinstance(problem, KeyboardInterrupt)
    assert seen == ['left-1', 'right-1']


@pytest.mark.parametrize('state', ['not_running', 'not_responding', 'crashed'])
def test_a_dead_neighbour_is_not_unaffected(state):
    class Neighbour:
        game_id = 'right-1'

        def status(self):
            return {'state': state}

    with pytest.raises(probe.CheckFailed, match='right-1'):
        probe.Run(None, [Neighbour()]).screens_of_others(None)


def test_a_report_in_any_language_can_be_shown(tmp_path):
    """A pipe on Windows has an old encoding that can't hold every letter."""
    code = ('import sys; from cake_minecraft_mcp import probe; '
            'probe.main.__globals__["probe"] = lambda *args: print("\\u51fa\\u9519") or True; '
            'sys.exit(probe.main([sys.argv[1]]))')
    profile = tmp_path / 'x.toml'
    profile.write_text("project = '.'\ngradle = ['g']\ntask = ':t'\nmc_version = '1'\nloader = 'l'\nnames = 'n'\n"
                       "gradle_java = 'j'\nrun_dir = 'run'\n")
    result = subprocess.run([sys.executable, '-c', code, str(profile)], capture_output=True,
                            env=dict(os.environ) | {'PYTHONIOENCODING': 'cp1252'})
    assert result.returncode == 0, result.stderr

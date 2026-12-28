import sys
from pathlib import Path

from mc_dev_bridge import probe

FAKE = Path(__file__).with_name('fake_game.py')


def run(tmp_path, monkeypatch, capsys, mode, *extra):
    monkeypatch.setenv('FAKE_MODE', mode)
    monkeypatch.setattr('mc_dev_bridge.slots.default_bases', lambda: (tmp_path / 'cake', tmp_path / 'skill'))
    project = tmp_path / 'project'
    project.mkdir()
    (project / 'gradlew.bat').write_text(f'@"{sys.executable}" "{FAKE}" %*\n')
    (tmp_path / 'agent.jar').write_bytes(b'')
    profile = tmp_path / 'fake.toml'
    profile.write_text(f"project = '{project}'\ngradle = ['gradlew.bat']\ntask = ':runClient'\nmc_version = '1.20.4'\n"
                       "loader = 'fabric'\nnames = 'mojang'\ngradle_java = 'jdk'\nrun_dir = 'run'\n"
                       "probe_click = [163, 202]\nprobe_screen = 'OptionsScreen'\n")
    result = probe.main([str(profile), '--agent', str(tmp_path / 'agent.jar'), '--home', str(tmp_path / 'home'), *extra])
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

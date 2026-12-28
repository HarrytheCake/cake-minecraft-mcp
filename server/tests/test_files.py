import pytest

from cake_minecraft_mcp.client import BridgeError
from cake_minecraft_mcp.profile import Profile
from cake_minecraft_mcp.runfolder import prepare_run_folder

OURS = {'guiScale:2', 'pauseOnLostFocus:false', 'onboardAccessibility:false', 'tutorialStep:none', 'joinedFirstServer:true'}


def test_options_are_kept(tmp_path):
    options = tmp_path / 'options.txt'
    before = 'version:3700\nfov:0.5\nguiScale:3\nkey_key.jump:key.keyboard.space\nlang:zh_cn\n'
    options.write_text(before, encoding='utf-8')
    prepare_run_folder(tmp_path)
    prepare_run_folder(tmp_path)
    lines = options.read_text(encoding='utf-8').splitlines()
    assert lines[:3] == ['version:3700', 'fov:0.5', 'key_key.jump:key.keyboard.space']
    assert 'lang:zh_cn' in lines and OURS <= set(lines)
    assert len(lines) == 4 + len(OURS)
    assert (tmp_path / 'options.txt.before-bridge').read_text(encoding='utf-8') == before


def test_new_run_folder(tmp_path):
    prepare_run_folder(tmp_path / 'a' / 'run')
    assert set((tmp_path / 'a/run/options.txt').read_text().splitlines()) == OURS
    assert not (tmp_path / 'a/run/options.txt.before-bridge').exists()


GOOD = '''
project = '{project}'
gradle = ["gradlew.bat"]
task = ":runClient"
mc_version = "1.20.4"
loader = "fabric"
names = "mojang"
gradle_java = "C:/jdk"
run_dir = "1.20.4/run"
probe_click = [163, 202]
probe_screen = "OptionsScreen"
'''


def test_profile(tmp_path):
    file = tmp_path / 'my-mod.toml'
    file.write_text(GOOD.format(project=tmp_path))
    profile = Profile.load(file)
    assert profile.name == 'my-mod'
    assert profile.run_dir == tmp_path / '1.20.4' / 'run'
    assert profile.start_timeout_s == 900
    assert profile.probe_click == (163, 202)


@pytest.mark.parametrize('change, word', [
    (('task = ":runClient"', ''), 'task'),
    (('task = ":runClient"', 'task = 5'), 'task'),
    (('names = "mojang"', 'names = "mojang"\ntypo = 1'), 'typo'),
    (('run_dir = "1.20.4/run"', 'run_dir = "../elsewhere"'), 'run_dir'),
    (('gradle = ["gradlew.bat"]', 'gradle = []'), 'gradle'),
])
def test_bad_profiles(tmp_path, change, word):
    file = tmp_path / 'my-mod.toml'
    file.write_text(GOOD.format(project=tmp_path).replace(*change))
    with pytest.raises(BridgeError) as e:
        Profile.load(file)
    assert e.value.code == 'BAD_PROFILE' and word in str(e.value)

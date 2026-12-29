import json
import os

import pytest

from cake_minecraft_mcp.client import BridgeError
from cake_minecraft_mcp.gamelog import NewErrors
from cake_minecraft_mcp.profile import Profile, list_profiles, load_by_name
from cake_minecraft_mcp.runfolder import prepare_run_folder
from cake_minecraft_mcp.session import create_session, read_answer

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


def test_every_other_byte_of_the_options_stays(tmp_path):
    """1.12.2 on Java 8 writes the PC's own encoding, here Chinese GBK. Other line ends stay as well."""
    options = tmp_path / 'options.txt'
    options.write_bytes(b'version:1343\r\nguiScale:0\r\nlastServer:' + '\u6211\u7684'.encode('gbk') + b'\x85\xff\r\n\nodd\x0c:1\nlast:1')
    prepare_run_folder(tmp_path)
    data = options.read_bytes()
    kept = b'version:1343\r\nlastServer:' + '\u6211\u7684'.encode('gbk') + b'\x85\xff\r\n\nodd\x0c:1\nlast:1'
    assert data.startswith(kept)
    assert set(data[len(kept):].decode().split()) == OURS
    prepare_run_folder(tmp_path)
    assert options.read_bytes() == data


def test_an_interrupted_write_leaves_the_options_whole(tmp_path, monkeypatch):
    options = tmp_path / 'options.txt'
    options.write_bytes(b'fov:0.5\n')

    def power_cut(source, target):
        raise KeyboardInterrupt

    monkeypatch.setattr(os, 'replace', power_cut)
    with pytest.raises(KeyboardInterrupt):
        prepare_run_folder(tmp_path)
    assert options.read_bytes() == b'fov:0.5\n'
    assert not (tmp_path / 'options.txt.before-bridge').exists()  # half a copy would pass for a whole one


def test_options_held_for_a_moment_by_another_program(tmp_path):
    import threading
    options = tmp_path / 'options.txt'
    options.write_bytes(b'fov:0.5\n')
    reader = options.open('rb')  # Windows refuses to replace a file while Python has it open
    threading.Timer(0.3, reader.close).start()
    prepare_run_folder(tmp_path)
    assert options.read_bytes().startswith(b'fov:0.5\n')
    assert OURS <= set(options.read_text().split())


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
    assert profile.world is None and profile.allowed_jvm_args == ()


def test_a_profile_with_a_world_and_jvm_arguments(tmp_path):
    file = tmp_path / 'my-mod.toml'
    for given, path in ((tmp_path / 'worlds/test', tmp_path / 'worlds/test'), ('worlds/test', tmp_path / 'worlds/test')):
        file.write_text(GOOD.format(project=tmp_path) + f"world = '{given}'\nallowed_jvm_args = ['-Dmymod.', '-Xmx']\n")
        profile = Profile.load(file)
        assert profile.world == path and profile.allowed_jvm_args == ('-Dmymod.', '-Xmx')


@pytest.mark.parametrize('change, word', [
    (('task = ":runClient"', ''), 'task'),
    (('task = ":runClient"', 'task = 5'), 'task'),
    (('task = ":runClient"', 'task = "runClient"'), 'full path'),  # Gradle would run it, but without the bridge
    (('task = ":runClient"', 'task = "fabric:runClient"'), 'full path'),
    (('names = "mojang"', 'names = "mojang"\ntypo = 1'), 'typo'),
    (('run_dir = "1.20.4/run"', 'run_dir = "../elsewhere"'), 'run_dir'),
    (('gradle = ["gradlew.bat"]', 'gradle = []'), 'gradle'),
    (('names = "mojang"', 'names = "mojang"\nquiet_start = "yes"'), 'quiet_start'),
    (('names = "mojang"', 'names = "mojang"\nignore_input = 1'), 'ignore_input'),
    (('names = "mojang"', 'names = "mojang"\nname = "../x"'), 'name'),
    (('names = "mojang"', 'names = "mojang"\nworld = ""'), 'world'),
    (('names = "mojang"', 'names = "mojang"\nallowed_jvm_args = "-D"'), 'allowed_jvm_args'),
    (('names = "mojang"', 'names = "mojang"\nallowed_jvm_args = ["-Da.", ""]'), 'allowed_jvm_args'),  # would allow everything
] + [(('names = "mojang"', f'names = "mojang"\nallowed_calls = {wrong}'), 'with a dot') for wrong in (
    '"com.example"', '[1]', '[""]', '["com"]', '["com."]', '[".com.example"]', '["com..example"]', '["com.example*"]', '["java.lang.Runtime"]', '["javax.script"]',
    '["sun.misc"]', '["jdk.internal"]', '["com.sun.jna"]', '["com.example", "java.lang"]', '["com.sun"]')])
def test_bad_profiles(tmp_path, change, word):
    file = tmp_path / 'my-mod.toml'
    file.write_text(GOOD.format(project=tmp_path).replace(*change))
    with pytest.raises(BridgeError) as e:
        Profile.load(file)
    assert e.value.code == 'BAD_PROFILE' and word in str(e.value)


def test_the_agent_learns_what_it_may_call(tmp_path):
    file = tmp_path / 'my-mod.toml'
    for entries, calls in (('', []), ("allowed_calls = ['com.example.mod', 'com.example.Other', 'javalin.a.', 'com.sunny.b']\n",
                                      ['com.example.mod', 'com.example.Other', 'javalin.a', 'com.sunny.b'])):
        file.write_text(GOOD.format(project=tmp_path) + entries)
        _, folder, _ = create_session(tmp_path / 'home', Profile.load(file))
        assert json.loads((folder / 'session.json').read_text())['allowed_calls'] == calls


@pytest.mark.parametrize('entries, options', [
    ('', {'quiet_start': True, 'ignore_input': False, 'allow_other_worlds': False}),
    ('quiet_start = false\nignore_input = true\nallow_other_worlds = true\n',
     {'quiet_start': False, 'ignore_input': True, 'allow_other_worlds': True}),
])
def test_the_agent_learns_the_options(tmp_path, entries, options):
    file = tmp_path / 'my-mod.toml'
    file.write_text(GOOD.format(project=tmp_path) + entries)
    game_id, folder, token = create_session(tmp_path / 'home', Profile.load(file))
    session = json.loads((folder / 'session.json').read_text())
    assert session['options'] == options
    assert session['game_id'] == game_id == 'my-mod-1' and session['token'] == token


def test_a_profile_is_found_by_name_only(tmp_path):
    for name in ('b', 'a'):
        (tmp_path / f'{name}.toml').write_text(GOOD.format(project=tmp_path) + 'name = "another"\n')
    (tmp_path / 'broken.toml').write_text('project = ')
    (tmp_path / 'notes.txt').write_text('')
    assert load_by_name(tmp_path, 'a').name == 'a'  # the name an agent used is the one it sees again
    for wrong in ('c', 'a.toml', '../a', str(tmp_path / 'a'), ''):
        with pytest.raises(BridgeError) as e:
            load_by_name(tmp_path, wrong)
        assert e.value.code == 'UNKNOWN_PROFILE' and 'a, b, broken' in str(e.value)
    a, b, broken = list_profiles(tmp_path)
    assert a == {'name': 'a', 'minecraft': '1.20.4', 'loader': 'fabric'} and b['name'] == 'b'
    assert broken['name'] == 'broken' and 'broken.toml' in broken['problem']


def test_no_profiles_yet(tmp_path):
    assert list_profiles(tmp_path / 'profiles') == []
    with pytest.raises(BridgeError, match='There are no profiles yet') as e:
        load_by_name(tmp_path / 'profiles', 'a')
    assert e.value.code == 'UNKNOWN_PROFILE'


def test_an_answer_that_cannot_be_read_yet(tmp_path, monkeypatch):
    (tmp_path / 'game.json').write_text('{"pid": 1}')
    with monkeypatch.context() as m:
        def locked(*args, **kwargs):
            raise PermissionError(13, 'used by another process')
        m.setattr('pathlib.Path.read_text', locked)
        assert read_answer(tmp_path, 'game.json') is None
    assert read_answer(tmp_path, 'game.json') == {'pid': 1}


def test_new_errors_in_the_log(tmp_path):
    log = tmp_path / 'gradle.log'
    errors = NewErrors(log)
    assert errors.next() is None  # no log yet
    log.write_text('> Task :compileJava\nerror: not from the game\n[12:00:00] [main/INFO]: [main/ERROR said nobody\n')
    assert errors.next() is None
    with log.open('a') as f:
        f.write('[12:00:01] [Render thread/ERROR] (Minecraft) first\n[28Dec2026 12:00:01.5] [main/FATAL] [forge/]: ' + 'x' * 900 + '\n')
        for i in range(6):
            f.write(f'[12:00:02] [main/ERROR]: number {i}\n')
        f.write('[12:00:03] [main/ERROR]: half a li')
    found = errors.next()
    assert len(found['lines']) == 5 and found['more'] == 3
    assert found['lines'][0] == '[12:00:01] [Render thread/ERROR] (Minecraft) first'
    assert len(found['lines'][1]) <= 300
    assert errors.next() is None
    with log.open('a') as f:
        f.write('ne\n')
    assert errors.next() == {'lines': ['[12:00:03] [main/ERROR]: half a line'], 'more': 0}

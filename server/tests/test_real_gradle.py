"""The real launcher, Gradle, init script and agent with a stand-in game. Needs: gradlew :agent:shadowJar :agent:testClasses"""
import json
import os
import shutil
import threading
import time
import zipfile
from pathlib import Path

import pytest

from cake_minecraft_mcp.client import BridgeError
from cake_minecraft_mcp.launcher import Launcher
from cake_minecraft_mcp.profile import Profile
from cake_minecraft_mcp.system import process_started_ms
from cake_minecraft_mcp.worldcopy import WORLD

REPO = Path(__file__).parents[2]
AGENT = REPO / 'agent/build/libs/cake-minecraft-mcp-agent.jar'
CLASSES = REPO / 'agent/build/classes/java/test'
pytestmark = [pytest.mark.xdist_group('gradle'),  # one after the other, in one Gradle daemon
              pytest.mark.skipif(not (AGENT.is_file() and CLASSES.is_dir() and 'JAVA_HOME' in os.environ),
                                 reason='needs JAVA_HOME and gradlew :agent:shadowJar :agent:testClasses')]


OWN = """
public class Own {
    public static void main(String[] args) throws Exception {
        if (java.util.Arrays.asList(args).contains("showing")) {
            java.util.List<String> seen = new java.util.ArrayList<>(java.util.List.of(args));
            seen.add(System.getProperty("mymod.text"));
            java.nio.file.Files.write(java.nio.file.Path.of("arguments"), seen);
            return;
        }
        if (args[0].equals("failing")) throw new IllegalStateException("no renderer");
        ProcessHandle me = ProcessHandle.current();
        java.nio.file.Files.writeString(java.nio.file.Path.of("pids"), me.pid() + " " + me.parent().get().pid());
        Thread.sleep(60_000);
    }
}
"""


@pytest.fixture
def start(tmp_path):
    (tmp_path / 'template').mkdir()
    (tmp_path / 'template/level.dat').write_bytes(b'level')
    project = tmp_path / 'A(1)'
    shutil.copytree(REPO / 'gradle/wrapper', project / 'gradle/wrapper')
    shutil.copy(REPO / 'gradlew.bat', project)
    (project / 'settings.gradle').write_text("rootProject.name = 'stand-in'\n")
    (project / 'src/main/java').mkdir(parents=True)
    (project / 'src/main/java/Own.java').write_text(OWN)
    (project / 'build.gradle').write_text(f"""
plugins {{ id 'java' }}
abstract class LateRun extends JavaExec {{ // like ModDevGradle: its own arguments come at the last moment
    void exec() {{
        args 'late'
        jvmArgs '-Dmymod.text=late'
        super.exec()
    }}
}}
['loading', 'failing', 'showing'].each {{ name ->
    tasks.register(name, JavaExec) {{
        classpath = sourceSets.main.runtimeClasspath
        mainClass = 'Own'
        args name
        workingDir = file('run')
    }}
}}
tasks.register('lateShowing', LateRun) {{
    classpath = sourceSets.main.runtimeClasspath
    mainClass = 'Own'
    args 'showing'
    workingDir = file('run')
}}
tasks.register('runClient', JavaExec) {{
    classpath = files('{CLASSES.as_posix()}', 'never-there')  // like the class folder of a project without code
    mainClass = 'net.minecraft.client.FakeMain'
    workingDir = file('run')
}}
tasks.register('runOther')
""")
    launcher = Launcher(AGENT, tmp_path / 'home', slot_bases=(tmp_path / 'cake', tmp_path / 'skill'))
    yield lambda task=':runClient', version='1.20.4', loader='fabric', **more: launcher.start(Profile(
        name='real', project=project, gradle=['gradlew.bat', '--console=plain'], task=task, mc_version=version,
        loader=loader, allow_mods=True, names='mojang', gradle_java=Path(os.environ['JAVA_HOME']), run_dir=project / 'run',
        start_timeout_s=60, world=tmp_path / 'template', allowed_jvm_args=('-Dmymod.', '-Xmx')), **more)
    for game in launcher.games:
        game.stop()


def test_start_click_and_stop(start):
    game = start()
    assert game.call('click', x=10, y=20)['after']['screen'] == 'OptionsScreen'
    assert game.stop() is True
    assert game.exit_code == 0


def test_the_same_game_again_without_gradle(start, tmp_path):
    start(jvm_args=['-Dmymod.first=1']).stop()
    game = start(copy=1, jvm_args=['-Dmymod.second=2'])
    assert game.profile.run_dir == tmp_path / 'home/copies/real-1'
    assert game.call('click', x=10, y=20)['after']['screen'] == 'OptionsScreen'
    assert game.stop() is True and game.exit_code == 0


@pytest.mark.parametrize('text', ['plain', 'two words, & 100% %PATH% (1)'])
def test_arguments_arrive_unchanged(start, tmp_path, text):
    """The task ends by itself, so the start fails, but its arguments are known."""
    with pytest.raises(BridgeError) as e:
        start(task=':showing', open_world=True, jvm_args=[f'-Dmymod.text={text}'])
    assert e.value.code == 'GAME_ENDED_EARLY', e.value
    seen = (tmp_path / 'A(1)/run/arguments').read_text(encoding='utf-8').splitlines()
    assert seen == ['showing', '--quickPlaySingleplayer', WORLD, text]  # the task's own argument is still there


def test_the_short_form_of_a_task_is_refused_at_once(start):
    with pytest.raises(BridgeError) as e:
        start(task=':show')  # Gradle would run :showing, but without the agent
    assert e.value.code == 'BUILD_FAILED' and 'full path of the task' in e.value.message


def test_ours_come_after_those_a_plugin_adds_late(start, tmp_path):
    with pytest.raises(BridgeError, match='GAME_ENDED_EARLY'):
        start(task=':lateShowing', open_world=True, jvm_args=['-Dmymod.text=mine'])
    seen = (tmp_path / 'A(1)/run/arguments').read_text(encoding='utf-8').splitlines()
    assert seen == ['showing', 'late', '--quickPlaySingleplayer', WORLD, 'mine']
    record = json.loads((tmp_path / 'home/commands/real.json').read_text(encoding='utf-8'))
    assert record['main_args'] == ['showing', 'late']


def test_the_record_has_only_the_projects_own_arguments(start, tmp_path):
    """Gradle joins some of ours with the project's: the last -Xmx counts, and each property has one value."""
    build = tmp_path / 'A(1)/build.gradle'
    build.write_text(build.read_text() + """
tasks.named('runClient') {
    jvmArgs '-Xmx300m', '-Dmymod.mode=a'
}
""")
    start(jvm_args=['-Dmymod.mode=b', '-Xmx200m', '-Dmymod.empty=', '-Dmymod.twice=1', '-Dmymod.twice=2']).stop()
    text = (tmp_path / 'home/commands/real.json').read_text(encoding='utf-8')
    record = json.loads(text)
    assert '-Xmx300m' in record['java_args'] and '-Dmymod.mode=a' in record['java_args'] and record['main_args'] == []
    assert not [part for part in ('-Xmx200m', 'mymod.empty', 'mymod.twice', 'mode=b', '-javaagent') if part in text]
    start(copy=1).stop()


LOADERS = {'fabric': ('net.fabricmc', 'fabric-loader', ('0.18.6', '0.19.3')), 'neoforge': ('net.neoforged', 'neoforge', ('21.1.200', '21.1.250'))}


@pytest.fixture
def needs_loader(tmp_path, monkeypatch):
    """A project with an old loader and a mod that needs a newer one."""
    monkeypatch.setattr('cake_minecraft_mcp.modrinth.read_url', lambda url, cancel: json.dumps(
        [{'version': v} for v in LOADERS['fabric'][2]] if 'fabricmc' in url else {'versions': LOADERS['neoforge'][2]}).encode())

    def make(loader, written_as):
        group, module, versions = LOADERS[loader]
        project = tmp_path / 'A(1)'
        for version in versions:
            folder = project / 'repo' / group.replace('.', '/') / module / version
            folder.mkdir(parents=True)
            with zipfile.ZipFile(folder / f'{module}-{version}.jar', 'w'):
                pass
        (project / 'gradle.properties').write_text(f'neo_version={versions[0]}\nother_version=1.0.0\n')
        build = project / 'build.gradle'
        build.write_text(build.read_text() + f"""
repositories {{ maven {{ url = file('repo'); metadataSources {{ artifact() }} }} }}
dependencies {{ runtimeOnly "{group}:{module}:{written_as or versions[0]}" }}
""")
        (project / 'run/mods').mkdir(parents=True)
        with zipfile.ZipFile(project / 'run/mods/mine.jar', 'w') as jar:
            if loader == 'fabric':
                jar.writestr('fabric.mod.json', json.dumps({'id': 'mine', 'depends': {'fabricloader': f'>={versions[1]}'}}))
            else:
                jar.writestr('META-INF/neoforge.mods.toml', f'[[mods]]\nmodId="mine"\n[[dependencies.mine]]\nmodId="neoforge"\n'
                                                            f'type="required"\nversionRange="[{versions[1]},)"\n')
    return make


@pytest.mark.parametrize('loader, written_as', [('fabric', ''), ('neoforge', '${neo_version}')])
def test_mods_get_the_loader_they_need(start, needs_loader, tmp_path, loader, written_as):
    needs_loader(loader, written_as)
    with pytest.raises(BridgeError, match='GAME_ENDED_EARLY'):  # the task ends by itself
        start(task=':showing', loader=loader, version='1.21.1')
    group, module, (old, new) = LOADERS[loader]
    record = json.loads((tmp_path / 'home/commands/real.json').read_text(encoding='utf-8'))
    assert f'{module}-{new}.jar' in record['class_path'] and f'{module}-{old}.jar' not in record['class_path']
    assert (tmp_path / 'home/sessions/real-1/loader_was').read_text() == old
    assert (tmp_path / 'A(1)/gradle.properties').read_text() == f'neo_version={old}\nother_version=1.0.0\n'


def test_a_loader_that_cannot_be_changed(start, needs_loader):
    needs_loader('neoforge', '')
    with pytest.raises(BridgeError, match='mine.jar needs neoforge 21.1.250 or newer, and this start has 21.1.200') as e:
        start(task=':showing', loader='neoforge', version='1.21.1')
    assert e.value.code == 'LOADER_TOO_OLD'


def test_a_version_without_names(start):
    begin = time.monotonic()
    with pytest.raises(BridgeError, match='no names file for Minecraft 0.1') as e:
        start(version='0.1')
    assert e.value.code == 'NOT_ON_THIS_VERSION'
    assert time.monotonic() - begin < 40


def test_a_task_that_starts_no_java(start):
    with pytest.raises(BridgeError, match='JavaExec') as e:
        start(task=':runOther')
    assert e.value.code == 'BUILD_FAILED'


def test_a_cancelled_start_ends_the_game_but_not_the_daemon(start, tmp_path):
    """The agent isn't active yet, so only Gradle knows the game's process."""
    cancel, pids = threading.Event(), tmp_path / 'A(1)/run/pids'

    def cancel_once_loading(game):
        def wait():
            while not (pids.exists() and pids.read_text().count(' ')):
                time.sleep(0.05)
            started.extend(map(process_started_ms, map(int, pids.read_text().split())))
            cancel.set()
        threading.Thread(target=wait, daemon=True).start()

    started = []
    with pytest.raises(BridgeError) as e:
        start(task=':loading', cancel=cancel, created=cancel_once_loading)
    assert e.value.code == 'START_CANCELLED' and all(started)
    game, daemon = map(int, pids.read_text().split())
    end = time.monotonic() + 10
    while process_started_ms(game) and time.monotonic() < end:  # the daemon ends it, a moment after its client is gone
        time.sleep(0.05)
    assert process_started_ms(game) is None
    assert process_started_ms(daemon) == started[1]


def test_a_game_that_fails_before_the_agent_is_active(start):
    with pytest.raises(BridgeError, match='no renderer') as e:
        start(task=':failing')
    assert e.value.code == 'GAME_CRASHED' and e.value.details == {}


def test_a_compiler_error_is_no_crash(start, tmp_path):
    (tmp_path / 'A(1)/src/main/java/Own.java').write_text('public class Own { typo }')
    with pytest.raises(BridgeError, match='Own.java') as e:
        start(task=':loading')
    assert e.value.code == 'BUILD_FAILED'

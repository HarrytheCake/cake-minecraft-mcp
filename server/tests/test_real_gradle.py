"""The real launcher, Gradle, init script and agent with a stand-in game. Needs: gradlew :agent:shadowJar :agent:testClasses"""
import os
import shutil
import time
from pathlib import Path

import pytest

from cake_minecraft_mcp.client import BridgeError
from cake_minecraft_mcp.launcher import Launcher
from cake_minecraft_mcp.profile import Profile

REPO = Path(__file__).parents[2]
AGENT = REPO / 'agent/build/libs/cake-minecraft-mcp-agent.jar'
CLASSES = REPO / 'agent/build/classes/java/test'
pytestmark = [pytest.mark.xdist_group('gradle'),  # one after the other, in one Gradle daemon
              pytest.mark.skipif(not (AGENT.is_file() and CLASSES.is_dir() and 'JAVA_HOME' in os.environ),
                                 reason='needs JAVA_HOME and gradlew :agent:shadowJar :agent:testClasses')]


@pytest.fixture
def start(tmp_path):
    project = tmp_path / 'A(1)'
    shutil.copytree(REPO / 'gradle/wrapper', project / 'gradle/wrapper')
    shutil.copy(REPO / 'gradlew.bat', project)
    (project / 'settings.gradle').write_text("rootProject.name = 'stand-in'\n")
    (project / 'build.gradle').write_text(f"""
tasks.register('runClient', JavaExec) {{
    classpath = files('{CLASSES.as_posix()}')
    mainClass = 'net.minecraft.client.FakeMain'
    workingDir = file('run')
}}
tasks.register('runOther')
""")
    launcher = Launcher(AGENT, tmp_path / 'home', slot_bases=(tmp_path / 'cake', tmp_path / 'skill'))
    yield lambda task=':runClient', version='1.20.4': launcher.start(Profile(
        name='real', project=project, gradle=['gradlew.bat', '--console=plain'], task=task, mc_version=version,
        loader='fabric', names='mojang', gradle_java=Path(os.environ['JAVA_HOME']), run_dir=project / 'run',
        start_timeout_s=60))
    for game in launcher.games:
        game.stop()


def test_start_click_and_stop(start):
    game = start()
    assert game.call('click', x=10, y=20)['after']['screen'] == 'OptionsScreen'
    assert game.stop() is True
    assert game.exit_code == 0


def test_a_version_without_names(start):
    begin = time.monotonic()
    with pytest.raises(BridgeError, match='no names file for Minecraft 1.20.1') as e:
        start(version='1.20.1')
    assert e.value.code == 'NOT_ON_THIS_VERSION'
    assert time.monotonic() - begin < 40


def test_a_task_that_starts_no_java(start):
    with pytest.raises(BridgeError, match='JavaExec') as e:
        start(task=':runOther')
    assert e.value.code == 'BUILD_FAILED'

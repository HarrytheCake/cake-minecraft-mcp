import subprocess
import sys

import pytest

# as if this were another system; the standard library has to load as itself first
OTHER = """
import sys, subprocess, tempfile, json, tomllib, http.client, ctypes
from pathlib import Path
sys.platform = {platform!r}
from cake_minecraft_mcp import probe
root = Path(sys.argv[1])
(root / 'agent.jar').write_bytes(b'')
(root / 'x.toml').write_text('project = "."\\ngradle = ["gradlew"]\\ntask = ":runClient"\\nmc_version = "1.20.4"\\n'
                             'loader = "fabric"\\nnames = "mojang"\\ngradle_java = "jdk"\\nrun_dir = "run"\\n')
sys.exit(probe.main([str(root / 'x.toml'), '--agent', str(root / 'agent.jar'), '--home', str(root / 'home')]))
"""


@pytest.mark.parametrize('platform', ['linux', 'darwin'])
def test_other_systems_get_a_clear_answer(tmp_path, platform):
    result = subprocess.run([sys.executable, '-c', OTHER.format(platform=platform), str(tmp_path)],
                            capture_output=True, text=True)
    assert result.returncode == 1, result.stderr
    assert 'SYSTEM_NOT_SUPPORTED' in result.stdout and platform in result.stdout
    assert not (tmp_path / 'home').exists()

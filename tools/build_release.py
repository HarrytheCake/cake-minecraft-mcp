"""Builds the files of a release into dist/: the agent jar, the server as a wheel with that jar in it, and their SHA-256.

    python tools/build_release.py               after gradlew :agent:shadowJar
    python tools/build_release.py --tag v0.1.0  also checks that the tag names this version

With the wheel nobody needs a clone, a JDK 21 or a build: uvx starts the server from it.
"""
from __future__ import annotations

import argparse
import hashlib
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JAR = 'cake-minecraft-mcp-agent.jar'


def version_of(root: Path, tag: str | None = None) -> str:
    """The one version that both parts, and the tag, agree on."""
    found = {'gradle.properties': re.search(r'^version=(\S+)$', (root / 'gradle.properties').read_text('utf-8'), re.M)[1],
             'server/pyproject.toml': re.search(r'^version = "(.+)"$', (root / 'server/pyproject.toml').read_text('utf-8'), re.M)[1]}
    if tag is not None:
        found['the tag'] = tag.removeprefix('v')
    if len(set(found.values())) != 1:
        sys.exit('These versions differ: ' + ', '.join(f'{where} has {version}' for where, version in found.items()))
    return found['gradle.properties']


def check_jar(jar: Path, version: str) -> None:
    with zipfile.ZipFile(jar) as z:
        names = set(z.namelist())
        manifest = z.read('META-INF/MANIFEST.MF').decode()
    if f'Implementation-Version: {version}' not in manifest or 'Premain-Class: ' not in manifest:
        sys.exit(f"{jar.name} isn't the agent of {version}. Build it again with gradlew :agent:shadowJar")
    if missing := {'META-INF/LICENSE', 'META-INF/LICENSE-ASM.txt'} - names:
        sys.exit(f'{jar.name} lacks {", ".join(sorted(missing))}')


def build(root: Path, dist: Path, tag: str | None = None) -> list[Path]:
    version = version_of(root, tag)
    jar = root / 'agent/build/libs' / JAR
    if not jar.is_file():
        sys.exit(f'{JAR} is missing. Build it with gradlew :agent:shadowJar')
    check_jar(jar, version)
    if dist.exists():
        sys.exit(f'{dist} exists already. Move it away first')
    dist.mkdir(parents=True)
    with tempfile.TemporaryDirectory() as folder:  # a copy, so that no old jar stays behind in the sources
        server = Path(folder) / 'server'
        shutil.copytree(root / 'server', server, ignore=shutil.ignore_patterns('.venv', '__pycache__', '.pytest_cache', 'tests', '*.egg-info'))
        shutil.copy(jar, server / 'src/cake_minecraft_mcp' / JAR)
        shutil.copy(root / 'LICENSE', server / 'LICENSE')
        subprocess.run(['uv', 'build', '--wheel', '--out-dir', str(dist), str(server)], check=True)
    wheel = dist / f'cake_minecraft_mcp-{version}-py3-none-any.whl'
    with zipfile.ZipFile(wheel) as z:
        if z.read(f'cake_minecraft_mcp/{JAR}') != jar.read_bytes():
            sys.exit('The wheel has another jar in it')
    files = [Path(shutil.copy(jar, dist / JAR)), wheel]
    (dist / 'SHA256SUMS').write_text(''.join(f'{hashlib.sha256(f.read_bytes()).hexdigest()}  {f.name}\n' for f in files), encoding='utf-8', newline='\n')
    (dist / '.gitignore').unlink(missing_ok=True)  # uv makes one; it's no file of the release
    return [*files, dist / 'SHA256SUMS']


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('--tag')
    parser.add_argument('--out', type=Path, default=ROOT / 'dist')
    options = parser.parse_args()
    for file in build(ROOT, options.out, options.tag):
        print(f'{file.name}  {file.stat().st_size} bytes')

import zipfile

import build_release as br
import pytest


def project(root, gradle='1.2.0', python='1.2.0'):
    (root / 'server').mkdir()
    (root / 'gradle.properties').write_text(f'org.gradle.jvmargs=-Xmx1G\nversion={gradle}\n')
    (root / 'server/pyproject.toml').write_text(f'[project]\nname = "x"\nversion = "{python}"\n')
    return root


def test_the_version_is_the_same_everywhere(tmp_path):
    root = project(tmp_path)
    assert br.version_of(root) == br.version_of(root, 'v1.2.0') == '1.2.0'
    with pytest.raises(SystemExit, match='the tag has 1.3.0'):
        br.version_of(root, 'v1.3.0')


def test_two_versions_are_an_error(tmp_path):
    with pytest.raises(SystemExit, match='server/pyproject.toml has 1.1.0'):
        br.version_of(project(tmp_path, python='1.1.0'))


def test_the_parts_of_this_repo_have_one_version():
    assert br.version_of(br.ROOT)


@pytest.mark.parametrize('version, licence, why', [('1.2.0', True, None), ('1.1.0', True, "isn't the agent of 1.2.0"), ('1.2.0', False, 'lacks META-INF/LICENSE$')])
def test_only_this_versions_agent_with_its_licences_is_released(tmp_path, version, licence, why):
    jar = tmp_path / br.JAR
    with zipfile.ZipFile(jar, 'w') as z:
        z.writestr('META-INF/MANIFEST.MF', f'Premain-Class: a.Agent\nImplementation-Version: {version}\n')
        z.writestr('META-INF/LICENSE-ASM.txt', 'x')
        if licence:
            z.writestr('META-INF/LICENSE', 'x')
    if why is None:
        br.check_jar(jar, '1.2.0')
    else:
        with pytest.raises(SystemExit, match=why):
            br.check_jar(jar, '1.2.0')

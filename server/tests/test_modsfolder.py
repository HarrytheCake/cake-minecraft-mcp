import hashlib
import json

import pytest

from cake_minecraft_mcp.modrinth import ModFile
from cake_minecraft_mcp.modsfolder import OURS, clean, fabric_bound, install, loader_needed, maven_bound, numbers, takes_release_jars
from fake_modrinth import FakeModrinth, jar


@pytest.fixture
def add(tmp_path):
    """add(name, content): a mod from Modrinth in the run folder tmp_path/run."""
    def add(name, content, loader='fabric'):
        path = tmp_path / f'kept-{name}'
        path.write_bytes(content)
        return install(tmp_path / 'run', [ModFile(name, '1', f'{name}.jar', '', hashlib.sha512(content).hexdigest())], [path], loader)
    return add


def there(tmp_path):
    return sorted(path.name for path in (tmp_path / 'run/mods').iterdir())


def own(tmp_path, name, content=b'mine'):
    (tmp_path / 'run/mods').mkdir(parents=True, exist_ok=True)
    (tmp_path / 'run/mods' / name).write_bytes(content)


def test_only_ours_are_taken_out(tmp_path, add):
    own(tmp_path, 'mine.jar')
    assert add('new', jar('new')) == []
    assert there(tmp_path) == ['mine.jar', 'new.jar']
    clean(tmp_path / 'run')
    assert there(tmp_path) == ['mine.jar'] and not (tmp_path / 'run' / OURS).exists()
    clean(tmp_path / 'run')


def test_a_file_that_was_changed_stays(tmp_path, add):
    add('new', jar('new'))
    own(tmp_path, 'new.jar', b'the author put another one here')
    clean(tmp_path / 'run')
    assert there(tmp_path) == ['new.jar']


def test_a_half_copied_file_goes(tmp_path):
    own(tmp_path, 'new.jar.part')
    (tmp_path / 'run' / OURS).write_text(json.dumps({'new.jar': 'x'}))
    clean(tmp_path / 'run')
    assert there(tmp_path) == []


def test_the_list_cannot_name_files_elsewhere(tmp_path):
    own(tmp_path, 'mine.jar')
    (tmp_path / 'other.jar').write_bytes(b'x')
    (tmp_path / 'run' / OURS).write_text(json.dumps({'../../other.jar': hashlib.sha512(b'x').hexdigest()}))
    clean(tmp_path / 'run')
    assert (tmp_path / 'other.jar').exists()


@pytest.mark.parametrize('file, content', [('New.jar', b'same name'), ('other-name.jar', jar('new'))])
def test_the_authors_own_mod_counts(tmp_path, add, file, content):
    own(tmp_path, file, content)
    assert add('new', jar('new', needs='>=1')) == [{'mod': 'new', 'file': file}]
    assert there(tmp_path) == [file] and not (tmp_path / 'run' / OURS).exists()


def needed(tmp_path, loader='fabric', web=None):
    return loader_needed(tmp_path / 'run', loader, lambda url: (web or FakeModrinth()).read(url, None))


def test_the_loader_that_all_mods_take(tmp_path):
    assert needed(tmp_path) is None
    own(tmp_path, 'a.jar', jar('a'))
    own(tmp_path, 'b.jar', b'no archive')
    assert needed(tmp_path) is None
    own(tmp_path, 'c.jar', jar('c', needs='>=0.17'))
    own(tmp_path, 'd.jar', jar('d', inside=[jar('inner', needs='>=0.19')]))  # 0.19 never was a version
    assert needed(tmp_path) == {'name': 'fabricloader', 'at_least': '0.19.3', 'needed_by': 'd.jar'}
    web = FakeModrinth()
    web.offline = True
    assert needed(tmp_path, web=web)['at_least'] == '0.19'


def test_the_neoforge_that_all_mods_take(tmp_path):
    own(tmp_path, 'a.jar', jar('a', 'neoforge', '[21.1.200,)'))
    own(tmp_path, 'b.jar', jar('b', 'neoforge', inside=[jar('c', 'neoforge', '[21.1.201,21.2)')]))
    assert needed(tmp_path, 'neoforge') == {'name': 'neoforge', 'at_least': '21.1.250', 'needed_by': 'b.jar'}
    assert needed(tmp_path, 'forge') is None


@pytest.mark.parametrize('rule, bound', [('*', None), ('', None), ('>=0.15.0', '0.15.0'), ('>=0.15 <1', '0.15'), ('0.16.x', '0.16.x'), ('<1', None),
                                         (['>=0.17', '>=0.15.11'], '0.15.11'), (['>=0.17', '*'], None), ('>= 0.14', '0.14'), ('~0.16.9', '0.16.9')])
def test_fabrics_rules(rule, bound):
    assert fabric_bound(rule) == bound


@pytest.mark.parametrize('rule, bound', [('', None), ('*', None), ('[21.1.5,)', '21.1.5'), ('(,21.1]', None), ('21.0.110-beta', '21.0.110-beta'),
                                         ('[21.1,21.2),[21.4,)', '21.1')])
def test_mavens_rules(rule, bound):
    assert maven_bound(rule) == bound


def test_versions_are_compared_as_numbers():
    assert numbers('0.19') == numbers('0.19.0') < numbers('0.19.3') < numbers('0.20.1') and numbers('0.16.x') == (0, 16)


def test_where_release_jars_load():
    assert takes_release_jars('1.16.5', 'fabric') and takes_release_jars('1.20.4', 'neoforge') and takes_release_jars('26.1.2', 'neoforge')
    assert takes_release_jars('1.21.1', 'forge') and not takes_release_jars('1.20.1', 'forge') and not takes_release_jars('1.12.2', 'forge')

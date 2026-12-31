import threading

import pytest

from cake_minecraft_mcp.client import BridgeError
from cake_minecraft_mcp.modrinth import Modrinth
from fake_modrinth import FakeModrinth, jar


@pytest.fixture
def web():
    return FakeModrinth()


@pytest.fixture
def find(web, tmp_path):
    return lambda *names: Modrinth(tmp_path / 'kept', web.read).find(names, '1.20.4', 'fabric', threading.Event())


def shown(found):
    return {file.mod: (file.version, file.needed_by) for file in found.files}


def code(call):
    with pytest.raises(BridgeError) as e:
        call()
    return e.value


def test_libraries_of_libraries_come_along(web, find):
    web.add('base', '1')
    web.add('library', '2', ['base'])
    web.add('extra', '1')
    web.add('mod', '3', ['library', 'optional?extra'])
    found = find('mod')
    assert shown(found) == {'mod': ('3', None), 'library': ('2', 'mod'), 'base': ('1', 'library')} and not found.missing


def test_the_newest_release_for_this_version_and_loader(web, find):
    web.add('mod', '1')
    web.add('mod', '2')
    web.add('mod', '3', kind='beta')
    web.add('mod', '4', mc='1.21.1')
    web.add('mod', '5', loader='neoforge')
    assert shown(find('mod')) == {'mod': ('2', None)}
    assert shown(find('mod@1')) == {'mod': ('1', None)} == shown(find('mod@Vmod1'))
    error = code(lambda: find('mod@4'))
    assert error.code == 'MOD_NOT_FOUND' and 'Newest: 3, 2, 1.' in error.message


def test_a_beta_if_there_is_nothing_else(web, find):
    web.add('mod', '1', kind='alpha')
    web.add('mod', '2', kind='beta')
    web.add('mod', '3', kind='alpha')
    assert shown(find('mod')) == {'mod': ('2', None)}


def test_a_library_has_the_version_that_a_mod_asks_for(web, find):
    web.add('old-need', '1')
    web.add('new-need', '1')
    web.add('library', '1', ['old-need'])
    web.add('library', '2', ['new-need'])
    web.add('library', '3')
    web.add('any', '1', ['library'])
    web.add('first', '1', ['library@1'])
    web.add('second', '1', ['library@2'])
    assert shown(find('any'))['library'] == ('3', 'any')
    assert shown(find('any', 'first')) == {'any': ('1', None), 'first': ('1', None), 'library': ('1', 'any'), 'old-need': ('1', 'library')}
    both = shown(find('any', 'first', 'second'))  # the newer of two
    assert both['library'] == ('2', 'any') and 'new-need' in both and 'old-need' not in both
    assert shown(find('first', 'library'))['library'] == ('3', None)  # named: its newest


def test_a_version_for_another_minecraft_is_not_taken(web, find):
    web.add('library', '1', mc='1.19')
    web.add('library', '2')
    web.add('mod', '1', ['library@1'])
    assert shown(find('mod'))['library'] == ('2', 'mod')


def test_mods_that_need_each_other(web, find):
    web.add('one', '1', ['two'])
    web.add('two', '1', ['one'])
    assert shown(find('one')) == {'one': ('1', None), 'two': ('1', 'one')}


def test_a_library_can_be_left_out(web, find):
    web.add('base', '1')
    web.add('fabric-api', '1', ['base'])
    web.add('mod', '1', ['fabric-api'])
    assert shown(find('mod', '-fabric-api')) == {'mod': ('1', None)}


def test_what_modrinth_does_not_have(web, find):
    web.add('elsewhere', '1', mc='1.21.1')
    web.add('mod', '1', ['elsewhere', 'curse-only.jar'])
    assert find('mod').missing == [
        {'mod': 'elsewhere', 'needed_by': 'mod', 'why': 'It has no build for Minecraft 1.20.4 on fabric.'},
        {'mod': 'curse-only.jar', 'needed_by': 'mod', 'why': 'It is not on Modrinth.'}]
    assert code(lambda: find('nothing')).code == 'MOD_NOT_FOUND'
    assert 'no build for Minecraft 1.20.4 on fabric' in code(lambda: find('elsewhere')).message


@pytest.mark.parametrize('name', ['', 'a', '../mod', 'a/b', 'a b', 'mod@', '-mod@1', 'https://modrinth.com/mod/jei'])
def test_wrong_names(find, name):
    assert code(lambda: find(name)).code == 'BAD_MOD_NAME'


@pytest.mark.parametrize('name', ['../evil.jar', 'a\\b.jar', 'C:evil.jar', 'pack.zip'])
def test_a_file_name_cannot_lead_elsewhere(web, find, name):
    web.add('mod', '1', name=name)
    assert code(lambda: find('mod')).code == 'MOD_REFUSED'


def test_files_only_from_modrinths_own_address(web, find):
    web.add('mod', '1')
    web.versions['Vmod1']['files'][0]['url'] = 'https://example.com/mod.jar'
    assert code(lambda: find('mod')).code == 'MOD_REFUSED'


def test_a_file_is_checked_and_kept(web, find, tmp_path):
    web.add('mod', '1')
    files, modrinth, never = find('mod').files, Modrinth(tmp_path / 'kept', web.read), threading.Event()
    path, = modrinth.fetch(files, never)
    assert path.read_bytes() == jar('mod')
    web.asked.clear()
    assert modrinth.fetch(files, never) == [path] and not web.asked
    path.write_bytes(b'damaged')
    assert modrinth.fetch(files, never) == [path] and path.read_bytes() == jar('mod')
    path.unlink()
    web.files[files[0].url] = b'something else'
    assert code(lambda: modrinth.fetch(files, never)).code == 'MOD_DAMAGED' and not path.exists()


def test_a_file_that_cannot_be_saved(web, find, tmp_path):
    web.add('mod', '1')
    (tmp_path / 'file').write_bytes(b'')
    assert code(lambda: Modrinth(tmp_path / 'file', web.read).fetch(find('mod').files, threading.Event())).code == 'MOD_NOT_SAVED'


def test_without_internet(web, find):
    web.offline = True
    assert code(lambda: find('mod')).code == 'MODRINTH_NOT_REACHED'


def test_cancelled(web, tmp_path):
    cancel = threading.Event()
    cancel.set()
    assert code(lambda: Modrinth(tmp_path, web.read).find(['mod'], '1.20.4', 'fabric', cancel)).code == 'START_CANCELLED'

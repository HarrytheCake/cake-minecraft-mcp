"""The world an agent plays in is a copy. Everything else in saves belongs to the author."""
import _winapi
import gzip
import msvcrt
import os
import stat
import subprocess
import sys
import threading

import pytest

from cake_minecraft_mcp.client import BridgeError
from cake_minecraft_mcp.worldcopy import MARKER, WORLD, copy_world


@pytest.fixture
def folders(tmp_path):
    template, run = tmp_path / 'template', tmp_path / 'run'
    (template / 'region').mkdir(parents=True)
    (template / 'level.dat').write_bytes(b'level')
    (template / 'region/r.0.0.mca').write_bytes(b'blocks')
    (template / 'session.lock').write_bytes(b'\xe2\x98\x83')
    run.mkdir()
    return template, run


def files(folder):
    return {p.relative_to(folder).as_posix(): p.read_bytes() for p in folder.rglob('*') if p.is_file()}


def refused(template, run, code):
    before = files(run)
    with pytest.raises(BridgeError) as e:
        copy_world(template, run)
    assert e.value.code == code, e.value
    assert files(run) == before
    return e.value.message


def test_a_copy(folders):
    template, run = folders
    before = files(template)
    copy_world(template, run)
    copied = files(run / 'saves' / WORLD)
    assert copied.pop(MARKER)
    assert copied == {'level.dat': b'level', 'region/r.0.0.mca': b'blocks'}
    assert files(template) == before


def test_the_old_copy_is_replaced_and_nothing_else(folders):
    template, run = folders
    other = run / 'saves/My World'
    other.mkdir(parents=True)
    (other / 'level.dat').write_bytes(b'precious')
    copy_world(template, run)
    copy = run / 'saves' / WORLD
    (copy / 'region/r.1.0.mca').write_bytes(b'played')
    (copy / 'level.dat').write_bytes(b'changed')
    (copy / 'level.dat').chmod(stat.S_IREAD)
    (copy / 'datapacks/a').mkdir(parents=True)
    copy_world(template, run)
    assert set(files(copy)) == {MARKER, 'level.dat', 'region/r.0.0.mca'} and (copy / 'level.dat').read_bytes() == b'level'
    assert not (copy / 'datapacks').exists()
    assert files(other) == {'level.dat': b'precious'}


def test_a_read_only_template_gives_a_world_the_game_can_save(folders):
    template, run = folders
    (template / 'level.dat').chmod(stat.S_IREAD)
    copy_world(template, run)
    (run / 'saves' / WORLD / 'level.dat').write_bytes(b'saved')
    (template / 'level.dat').chmod(stat.S_IWRITE)


@pytest.mark.parametrize('name', [WORLD, WORLD.upper()])
def test_a_world_without_our_marker_is_never_touched(folders, name):
    template, run = folders
    (run / 'saves' / name).mkdir(parents=True)
    (run / 'saves' / name / 'level.dat').write_bytes(b'precious')
    assert MARKER in refused(template, run, 'WORLD_NOT_OURS')


def test_a_marker_that_is_not_our_file(folders):
    template, run = folders
    (run / 'saves' / WORLD / MARKER).mkdir(parents=True)
    refused(template, run, 'WORLD_NOT_OURS')


def test_a_file_in_place_of_the_world(folders):
    template, run = folders
    (run / 'saves').mkdir()
    (run / 'saves' / WORLD).write_bytes(b'precious')
    refused(template, run, 'WORLD_NOT_OURS')


def test_a_link_to_another_world(folders, tmp_path):
    template, run = folders
    real = tmp_path / 'real'
    real.mkdir()
    (real / MARKER).write_text('ours?')
    (real / 'level.dat').write_bytes(b'precious')
    (run / 'saves').mkdir()
    _winapi.CreateJunction(str(real), str(run / 'saves' / WORLD))
    refused(template, run, 'WORLD_NOT_OURS')
    assert (real / 'level.dat').read_bytes() == b'precious'


def test_a_linked_saves_folder(folders, tmp_path):
    template, run = folders
    real = tmp_path / 'real'
    (real / WORLD).mkdir(parents=True)
    (real / WORLD / MARKER).write_text('ours?')
    _winapi.CreateJunction(str(real), str(run / 'saves'))
    refused(template, run, 'WORLD_NOT_OURS')


def test_a_link_inside_the_old_copy(folders, tmp_path):
    """Only the link goes, not what it leads to."""
    template, run = folders
    copy_world(template, run)
    real = tmp_path / 'real'
    (real / 'deep').mkdir(parents=True)
    (real / 'deep/kept').write_bytes(b'precious')
    for place in ('linked', 'region/linked'):
        _winapi.CreateJunction(str(real), str(run / 'saves' / WORLD / place))
    copy_world(template, run)
    assert (real / 'deep/kept').read_bytes() == b'precious'
    assert not (run / 'saves' / WORLD / 'linked').exists() and not (run / 'saves' / WORLD / 'region/linked').exists()


def test_no_template(folders, tmp_path):
    template, run = folders
    assert 'world' in refused(None, run, 'NO_WORLD_TEMPLATE')
    refused(tmp_path / 'nowhere', run, 'NO_WORLD_TEMPLATE')
    (template / 'level.dat').unlink()
    assert 'level.dat' in refused(template, run, 'NO_WORLD_TEMPLATE')
    assert not (run / 'saves').exists()


def test_the_template_is_the_copy_itself(folders):
    template, run = folders
    copy_world(template, run)
    for wrong in (run / 'saves' / WORLD, run / 'saves' / WORLD.upper(), run / 'saves' / WORLD / 'inner'):
        wrong.mkdir(exist_ok=True)
        (wrong / 'level.dat').write_bytes(b'level')
        refused(wrong, run, 'NO_WORLD_TEMPLATE')


@pytest.mark.parametrize('which', ['template', 'copy'])
def test_a_world_that_is_open_in_a_game(folders, which):
    """Half of a template would be copied, and a copy opened by hand would lose its files."""
    template, run = folders
    copy_world(template, run)
    lock = template / 'session.lock' if which == 'template' else run / 'saves' / WORLD / 'session.lock'
    lock.write_bytes(b'\xe2\x98\x83')
    with lock.open('r+b') as f:  # Minecraft locks it like this
        msvcrt.locking(f.fileno(), msvcrt.LK_NBLCK, 1)
        with pytest.raises(BridgeError) as e:
            copy_world(template, run)
        assert e.value.code == 'WORLD_IN_USE'
        f.seek(0)
        msvcrt.locking(f.fileno(), msvcrt.LK_UNLCK, 1)
    assert (run / 'saves' / WORLD / 'level.dat').exists()
    copy_world(template, run)


def test_an_interrupted_copy_can_be_repeated(folders, monkeypatch):
    template, run = folders
    cancel = threading.Event()
    cancel.set()
    with pytest.raises(BridgeError) as e:
        copy_world(template, run, cancel)
    assert e.value.code == 'START_CANCELLED'
    copy_world(template, run)
    assert set(files(run / 'saves' / WORLD)) == {MARKER, 'level.dat', 'region/r.0.0.mca'}


def test_an_interrupted_deletion_can_be_repeated(folders, monkeypatch):
    template, run = folders
    copy_world(template, run)
    copy = run / 'saves' / WORLD
    (copy / 'zz').write_bytes(b'last')
    unlink, monkey = os.unlink, []

    def power_cut(path, *args, **kwargs):
        if str(path).endswith('zz') and not monkey:
            monkey.append(path)
            raise KeyboardInterrupt
        return unlink(path, *args, **kwargs)
    monkeypatch.setattr(os, 'unlink', power_cut)
    with pytest.raises(KeyboardInterrupt):
        copy_world(template, run)
    assert monkey and (copy / MARKER).exists()
    copy_world(template, run)
    assert 'zz' not in files(copy)


def test_a_template_with_read_only_folders_can_be_copied_again_and_again(folders):
    template, run = folders
    for folder in (template / 'region', template):
        os.chmod(folder, stat.S_IREAD)
        assert folder.stat().st_file_attributes & stat.FILE_ATTRIBUTE_READONLY
    try:
        for _ in range(4):
            copy_world(template, run)
            assert set(files(run / 'saves' / WORLD)) == {MARKER, 'level.dat', 'region/r.0.0.mca'}
    finally:
        for folder in (template / 'region', template):
            os.chmod(folder, stat.S_IWRITE)


def test_a_program_that_sits_in_the_copy(folders):
    """Windows deletes no folder that is a program's current one."""
    template, run = folders
    copy_world(template, run)
    copy = run / 'saves' / WORLD
    program = subprocess.Popen([sys.executable, '-c', 'input()'], cwd=copy, stdin=subprocess.PIPE,
                               creationflags=subprocess.CREATE_NO_WINDOW)
    try:
        (copy / 'old').write_bytes(b'')
        copy_world(template, run)
        assert set(files(copy)) == {MARKER, 'level.dat', 'region/r.0.0.mca'}
    finally:
        program.communicate(b'\n')
    copy_world(template, run)


def test_an_empty_folder_is_no_world_of_the_author(folders):
    template, run = folders
    (run / 'saves' / WORLD).mkdir(parents=True)
    copy_world(template, run)
    assert (run / 'saves' / WORLD / MARKER).exists()


@pytest.mark.parametrize('before', [b'\0', b'\1'])
def test_commands_work_in_the_copy(tmp_path, before):
    """In a world without cheats the game refuses nearly every command."""
    template, run = tmp_path / 'template', tmp_path / 'run'
    template.mkdir()
    level = b'\x0a\0\0\x01\0\x0dallowCommands%s\x01\0\x08hardcore\0\0'
    data = gzip.compress(level % before)
    (template / 'level.dat').write_bytes(data)
    copy_world(template, run)
    assert gzip.decompress((run / 'saves' / WORLD / 'level.dat').read_bytes()) == level % b'\1'
    assert (template / 'level.dat').read_bytes() == data

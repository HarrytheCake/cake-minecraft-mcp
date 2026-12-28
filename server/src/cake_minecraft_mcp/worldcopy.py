"""Copies the author's template world into the run folder. Of all worlds there, only this copy is ever changed or deleted."""
import gzip
import os
import shutil
import stat
import threading
import zlib
from collections.abc import Callable
from pathlib import Path

from .client import BridgeError

WORLD = 'cake-minecraft-mcp'  # the folder in saves
MARKER = 'cake-minecraft-mcp-copy.txt'
MARKER_TEXT = 'cake-minecraft-mcp made this copy of a world and replaces it at its next start. Without this file it leaves the world alone.\n'
LOCK = 'session.lock'
CHEATS = b'\x01\0\x0dallowCommands'  # one byte with this name; its value follows


def copy_world(template: Path | None, run_dir: Path, cancel: threading.Event | None = None) -> None:
    target = run_dir / 'saves' / WORLD
    _check_template(template, target)
    if os.path.lexists(target):
        _check_ours(target)
        _check_closed(target, 'The copy of the template world is open in a game.')
    elif os.path.lexists(target.parent):
        _check_no_link(target.parent)

    def copy_file(source: str, to: str) -> str:
        if cancel and cancel.is_set():
            raise BridgeError('START_CANCELLED', 'The start was cancelled while the world was copied.')
        return shutil.copyfile(source, to)  # only what's in it: the game couldn't save to a read-only file

    try:
        if target.exists():
            _empty(target, keep=MARKER)
        target.mkdir(parents=True, exist_ok=True)
        (target / MARKER).write_text(MARKER_TEXT, encoding='utf-8')  # first, so half a copy is ours as well
        shutil.copytree(template, target, ignore=shutil.ignore_patterns(LOCK, MARKER), copy_function=copy_file, dirs_exist_ok=True)
        _allow_commands(target / 'level.dat')
    except OSError as e:  # shutil.Error too
        raise BridgeError('WORLD_NOT_COPIED', f'The template world could not be copied to {target}: {str(e)[:500]}') from None


def _allow_commands(level: Path) -> None:
    """In a world without cheats the game refuses nearly every command."""
    try:
        data = gzip.decompress(level.read_bytes())
    except (gzip.BadGzipFile, EOFError, zlib.error):
        return  # nothing we know: the game will say what's wrong with it
    if CHEATS + b'\0' in data:
        level.write_bytes(gzip.compress(data.replace(CHEATS + b'\0', CHEATS + b'\1', 1)))


def _check_template(template: Path | None, target: Path) -> None:
    if template is None:
        why = 'has no entry `world`, a template world'
    elif not (template / 'level.dat').is_file():
        why = f'names a template world without a level.dat: {template}'
    elif _same_or_inside(template, target) or _same_or_inside(target, template):
        why = 'names the copy itself as template world'
    else:
        return _check_closed(template, 'The template world is open in a game, so a copy could be damaged.')
    raise BridgeError('NO_WORLD_TEMPLATE', f'This profile {why}. Ask the author for one, or start without open_world.')


def _same_or_inside(path: Path, folder: Path) -> bool:
    path, folder = (Path(os.path.normcase(p.resolve())) for p in (path, folder))
    return path.is_relative_to(folder)


def _check_ours(target: Path) -> None:
    _check_no_link(target.parent)
    _check_no_link(target)
    marker = target / MARKER
    if target.is_dir() and not any(target.iterdir()):
        return  # there's nothing to lose
    if not marker.is_file() or _is_link(marker):
        raise BridgeError('WORLD_NOT_OURS', f'{target} has no file {MARKER}, so the bridge did not make this world and '
                                            f'leaves it alone. Ask the author to move or rename it.')


def _check_no_link(folder: Path) -> None:
    if _is_link(folder):
        raise BridgeError('WORLD_NOT_OURS', f'{folder} is a link to another folder, so the bridge leaves it alone.')


def _is_link(path: Path) -> bool:
    """Also a junction, which Windows makes for `mklink /J` and Python doesn't call a symlink."""
    found = os.lstat(path)
    return stat.S_ISLNK(found.st_mode) or bool(getattr(found, 'st_file_attributes', 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT)


def _check_closed(world: Path, why: str) -> None:
    """The game locks this file while a world is open, and Windows then refuses to read it."""
    try:
        (world / LOCK).read_bytes()
    except FileNotFoundError:
        pass
    except OSError:
        raise BridgeError('WORLD_IN_USE', f'{why} Close it first: {world}') from None


def _empty(folder: Path, keep: str | None = None) -> None:
    """A link goes, but nothing it leads to. The copy's folder and its marker stay: they say that a rest is ours too."""
    for path in folder.iterdir():
        if _is_link(path):
            os.unlink(path)
        elif path.is_dir():
            _empty(path)
            _remove(os.rmdir, path)
        elif path.name != keep:
            _remove(os.unlink, path)


def _remove(how: Callable[[Path], None], path: Path) -> None:
    try:
        how(path)
    except PermissionError:  # perhaps read-only
        path.chmod(stat.S_IWRITE)
        how(path)

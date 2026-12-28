"""Shares the PC's client limit with the two other tools that start dev clients."""
import os
import shutil
import tempfile
from pathlib import Path

from .client import BridgeError


def default_bases() -> tuple[Path, Path]:
    return Path(tempfile.gettempdir()) / 'cake-smoke-slots', Path.home() / '.mc-dev-client-test'


class Slots:
    """One slot in the Cake smoke runner's system and one in mc-dev-client-test's."""

    def __init__(self, taken: list[Path]):
        self._taken = taken

    @staticmethod
    def reserve(bases: tuple[Path, Path] | None = None) -> 'Slots':
        cake, skill = bases or default_bases()
        taken: list[Path] = []
        me = str(os.getpid())
        for base, names, file, text in ((cake, ('slot0', 'slot1'), 'pid', me),
                                        (skill, ('slot-1', 'slot-2'), 'owner.txt', f'runner {me}\n')):
            base.mkdir(parents=True, exist_ok=True)
            for name in names:
                try:
                    (base / name).mkdir()
                except FileExistsError:
                    continue
                taken.append(base / name)
                try:
                    (base / name / file).write_text(text, encoding='ascii')
                except BaseException:
                    Slots(taken).release()
                    raise
                break
            else:
                Slots(taken).release()
                raise BridgeError('NO_FREE_SLOT', f'Two dev clients are already running. If not, look at who owns {base}.')
        return Slots(taken)

    @property
    def paths(self) -> list[Path]:
        return list(self._taken)

    def release(self) -> None:
        while self._taken:
            shutil.rmtree(self._taken.pop(), ignore_errors=True)  # someone may have removed it already

    @staticmethod
    def release_of_dead(paths: list[Path], pid: int) -> None:
        """Frees the slots of a server that is gone, but none that somebody took since."""
        for path in paths:
            for file in ('pid', 'owner.txt'):
                try:
                    if (path / file).read_text(encoding='ascii').split()[-1:] == [str(pid)]:
                        shutil.rmtree(path, ignore_errors=True)
                except OSError:
                    pass

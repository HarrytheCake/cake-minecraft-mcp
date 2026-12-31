"""Changes files that other programs may hold open for a moment, such as a virus scanner or a second server."""
import os
import threading
import time
from pathlib import Path

TRIES = 20
PAUSE_S = 0.1


def _patiently(change) -> None:
    for left in reversed(range(TRIES)):
        try:
            return change()
        except PermissionError:
            if not left:
                raise
            time.sleep(PAUSE_S)


def write_whole(path: Path, data: bytes) -> None:
    """The file has its old or its new content, never half of it."""
    temp = path.with_name(f'{path.name}.{os.getpid()}-{threading.get_ident()}.tmp')
    try:
        temp.write_bytes(data)
        _patiently(lambda: os.replace(temp, path))
    except BaseException:
        temp.unlink(missing_ok=True)
        raise


def remove(path: Path) -> None:
    _patiently(lambda: path.unlink(missing_ok=True))

"""Finds what the game logged as an error."""
import re
import threading
from pathlib import Path

# "[12:00:00] [main/ERROR] ..." in every version; what stands before the thread's name differs
ERROR = re.compile(r'^(\[[^\]]*\] )?\[[^\]]*/(ERROR|FATAL)\]')
MOST_LINES = 5
LONGEST_LINE = 300


class NewErrors:
    """Each error is returned once."""

    def __init__(self, log: Path):
        self._log = log
        self._position = 0
        self._reading = threading.Lock()  # several tools may ask at once

    def next(self) -> dict | None:
        with self._reading:
            return self._next()

    def _next(self) -> dict | None:
        try:
            with self._log.open('rb') as f:
                f.seek(self._position)
                data = f.read()
        except OSError:
            return None
        data = data[:data.rfind(b'\n') + 1]  # the last line may still be growing
        self._position += len(data)
        found = [line for line in data.decode('utf-8', 'replace').splitlines() if ERROR.match(line)]
        if not found:
            return None
        return {'lines': [line[:LONGEST_LINE] for line in found[:MOST_LINES]], 'more': max(0, len(found) - MOST_LINES)}

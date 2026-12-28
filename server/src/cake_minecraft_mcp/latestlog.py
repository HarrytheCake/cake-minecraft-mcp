"""Reads the game's own log while the game writes it. A position is a byte offset, always just after a whole line."""
import os
import re
from collections import deque
from collections.abc import Iterator
from pathlib import Path

from .client import BridgeError
from .system import open_shared

LONGEST_LINE = 500
LAST_BYTES = 1 << 16
# Everything before [CHAT] is in brackets: time, thread, source, kind of message. Whatever follows was written by someone
CHAT = re.compile(r'(?:\[[^\]]*\]:? |\([^)]*\) )*?\[CHAT\] (.*)', re.DOTALL)


class LatestLog:
    def __init__(self, path: Path):
        self.path = path

    def end(self) -> int:
        with self._open() as f:
            return f.seek(0, os.SEEK_END)

    def lines(self, position: int) -> Iterator[tuple[int, str]]:
        """Each whole line from there on, with the position after it. From the beginning if the log has started anew."""
        with self._open() as f:
            if position > f.seek(0, os.SEEK_END):
                position = 0
            f.seek(max(0, position - 1))
            if position:
                rest = f.readline()  # only a line end, unless the position is inside a line
                if not rest.endswith(b'\n'):
                    return
                position += len(rest) - 1
            for line in f:
                if not line.endswith(b'\n'):
                    return  # still being written
                position += len(line)
                yield position, line.rstrip(b'\r\n').decode('utf-8', 'replace')

    def last(self, count: int) -> list[str]:
        return [line for _, line in deque(self.lines(max(0, self.end() - LAST_BYTES)), count)]

    def _open(self):
        try:
            return open_shared(self.path)
        except OSError as e:
            raise BridgeError('NO_LOG', f'{self.path} can\'t be read ({type(e).__name__}), so nobody knows what the '
                                        f'game logged.') from None


def chat_text(line: str) -> str | None:
    """What stood in the chat, or None if this line isn't from there. A line break inside is written as \\n."""
    found = CHAT.match(line)
    return found[1] if found else None


def shortened(line: str) -> str:
    more = len(line) - LONGEST_LINE
    return f'{line[:LONGEST_LINE]} [{more} more characters]' if more > 0 else line

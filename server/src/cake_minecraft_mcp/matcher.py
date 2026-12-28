"""Regular expressions in a process of their own: a bad one can run for years, and Python can't stop it any other way."""
import json
import subprocess
import sys
import threading
from pathlib import Path

from .client import BridgeError
from .system import start_in_own_console

LIMIT_S = 10  # for one group of lines, with the start of the process
GROUP = 1000


class Matcher:
    """The process starts with the first lines and ends with the `with` block."""

    def __init__(self, pattern: str, limit_s: float = LIMIT_S):
        self._pattern = pattern
        self._limit_s = limit_s
        self._process: subprocess.Popen | None = None

    def __enter__(self) -> 'Matcher':
        return self

    def __exit__(self, *_) -> None:
        if self._process:
            self._process.kill()
            self._process.communicate()

    @property
    def pid(self) -> int:
        return self._process.pid

    def first(self, lines: list[str]) -> int | None:
        """The index of the first line with a match."""
        if not self._process:
            helper = Path(__file__).with_name('matcher_process.py')
            self._process = start_in_own_console([sys.executable, '-I', '-S', str(helper), str(self._limit_s + 1)], stdin=subprocess.PIPE,
                                                 stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
            self._ask(self._pattern)
        for start in range(0, len(lines), GROUP):
            if (found := self._ask(lines[start:start + GROUP])) is not None:
                return start + found
        return None

    def _ask(self, question) -> int | None:
        late = threading.Event()
        timer = threading.Timer(self._limit_s, lambda: (late.set(), self._process.kill()))
        timer.start()
        try:
            self._process.stdin.write(json.dumps(question).encode() + b'\n')
            self._process.stdin.flush()
            reply = json.loads(self._process.stdout.readline())
        except (OSError, ValueError):  # it was ended
            if late.is_set():
                raise BridgeError('REGEX_TOO_SLOW', f'The regular expression needed more than {self._limit_s:g} s for a few '
                                                    f'lines. Use a simpler one, or `text`.') from None
            raise BridgeError('BAD_REGEX', 'The regular expression could not be used. Try a simpler one, or `text`.') from None
        finally:
            timer.cancel()
        if 'error' in reply:
            raise BridgeError('BAD_REGEX', f'The regular expression is wrong: {reply["error"]}.')
        return reply['found']

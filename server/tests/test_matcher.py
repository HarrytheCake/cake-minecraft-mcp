"""A pattern from an agent may need years. It must not hold up the server."""
import json
import subprocess
import sys
import threading
import time
from pathlib import Path

import pytest

from cake_minecraft_mcp import matcher as matcher_module
from cake_minecraft_mcp.client import BridgeError
from cake_minecraft_mcp.matcher import Matcher
from cake_minecraft_mcp.system import process_started_ms


def test_it_finds_the_first_line():
    with Matcher(r'number (\d)$') as matcher:
        assert matcher.first(['number x', 'number 1', 'number 2']) == 1
        assert matcher.first(['nothing', '']) is None
        assert matcher.first([]) is None
        assert matcher.first(['第 3 number 3']) == 0
    with Matcher('重载.*完成') as matcher:
        assert matcher.first(['重载完成']) == 0


def test_a_wrong_pattern():
    with pytest.raises(BridgeError) as e:
        with Matcher('(unclosed') as matcher:
            matcher.first(['x'])
    assert e.value.code == 'BAD_REGEX' and 'position 0' in e.value.message


def test_an_endless_pattern_is_ended_and_blocks_nobody():
    ticks, done = [], threading.Event()

    def beat():
        while not done.wait(0.05):
            ticks.append(time.monotonic())
    threading.Thread(target=beat, daemon=True).start()
    begin = time.monotonic()
    with Matcher('(a+)+$', limit_s=2) as matcher:
        with pytest.raises(BridgeError) as e:
            matcher.first(['a' * 60 + 'b'])
        assert e.value.code == 'REGEX_TOO_SLOW'
        pid = matcher.pid
    done.set()
    assert time.monotonic() - begin < 5
    assert max(b - a for a, b in zip(ticks, ticks[1:])) < 0.5  # everything else went on
    assert process_started_ms(pid) is None


def test_a_wrong_pattern_is_found_without_any_line():
    with pytest.raises(BridgeError) as e:
        with Matcher('(unclosed') as matcher:
            matcher.first([])
    assert e.value.code == 'BAD_REGEX'


def test_a_slow_pattern_ends_even_if_nobody_ends_it():
    """The server may be killed meanwhile."""
    program = Path(matcher_module.__file__).with_name('matcher_process.py')
    begin = time.monotonic()
    result = subprocess.run([sys.executable, '-I', '-S', str(program), '1'], timeout=20, capture_output=True,
                            input=b'"(a+)+$"\n["' + b'a' * 60 + b'b"]\n', creationflags=subprocess.CREATE_NO_WINDOW)
    assert result.returncode and time.monotonic() - begin < 10


def test_a_pattern_that_is_slow_to_read_ends_even_if_nobody_ends_it():
    program = Path(matcher_module.__file__).with_name('matcher_process.py')
    pattern = '(?i)' + '[a-\U0010ffff]' * 20_000
    begin = time.monotonic()
    result = subprocess.run([sys.executable, '-I', '-S', str(program), '1'], timeout=30, capture_output=True,
                            input=json.dumps(pattern).encode() + b'\n', creationflags=subprocess.CREATE_NO_WINDOW)
    assert result.returncode and time.monotonic() - begin < 10


def test_nothing_stays_behind():
    with Matcher('x') as matcher:
        matcher.first(['x'])
        pid = matcher.pid
    assert process_started_ms(pid) is None

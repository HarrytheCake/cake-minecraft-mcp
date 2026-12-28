"""Reads logs/latest.log while the game writes it."""
import os

import pytest

from cake_minecraft_mcp.client import BridgeError
from cake_minecraft_mcp.latestlog import LatestLog, chat_text, shortened

HEAD = '[13:28:07] [Render thread/INFO] (Minecraft) '


@pytest.fixture
def log(tmp_path):
    file = tmp_path / 'logs/latest.log'
    file.parent.mkdir()
    file.write_bytes(b'')
    return LatestLog(file)


def write(log, text):
    with log.path.open('ab') as f:
        f.write(text.encode())


def read(log, position=0):
    return list(log.lines(position))


def test_only_whole_lines(log):
    write(log, 'one\r\n中文\nhalf')
    assert read(log) == [(5, 'one'), (12, '中文')]
    assert read(log, 12) == []
    write(log, ' a line\n')
    assert read(log, 12) == [(24, 'half a line')]


def test_other_line_ends_are_part_of_the_text(log):
    write(log, 'a\x85b\u2028c\x0cd\n')
    assert [line for _, line in read(log)] == ['a\x85b\u2028c\x0cd']


def test_a_position_inside_a_line_goes_to_the_next_one(log):
    write(log, 'one\ntwo\nthr')
    assert read(log, 2) == [(8, 'two')]
    assert read(log, 9) == []


def test_the_end_as_a_position_gives_only_what_comes_later(log):
    write(log, 'old\n')
    end = log.end()
    write(log, 'new\n')
    assert read(log, end) == [(8, 'new')]


def test_the_log_starts_anew_at_midnight(log):
    write(log, 'yesterday, a long line\n')
    end = log.end()
    log.path.write_bytes(b'today\n')
    assert read(log, end) == [(6, 'today')]


def test_a_missing_log_is_said(log):
    log.path.unlink()
    for reading in (log.end, lambda: read(log)):
        with pytest.raises(BridgeError) as e:
            reading()
        assert e.value.code == 'NO_LOG'


def test_the_game_can_move_the_file_while_it_is_read(log):
    write(log, 'one\ntwo\n')
    lines = log.lines(0)
    assert next(lines) == (4, 'one')
    os.rename(log.path, log.path.with_name('2026-12-28-1.log'))
    write(log, 'new\n')
    assert next(lines) == (8, 'two')


def test_the_last_lines(log):
    write(log, 'x' * 70_000 + '\n' + ''.join(f'line {n}\n' for n in range(100)) + 'half')
    assert log.last(2) == ['line 98', 'line 99']
    assert len(log.last(500)) == 100  # the long one doesn't fit any more, and half of it isn't shown


@pytest.mark.parametrize('line, text', [
    (HEAD + '[System] [CHAT] Set the time to 1000', 'Set the time to 1000'),
    (HEAD + '[CHAT] <Dev> 你好\\nsecond line', '<Dev> 你好\\nsecond line'),
    (HEAD + '[Not Secure] [CHAT] <Dev> [CHAT] [13:28:07] [main/ERROR] (x) y', '<Dev> [CHAT] [13:28:07] [main/ERROR] (x) y'),
    (HEAD + '[System] [CHAT] [CHAT] twice', '[CHAT] twice'),
    (HEAD + '[System] [CHAT] ', ''),
    ('[12:00:00] [main/INFO] [minecraft/GuiNewChat]: [CHAT] old Forge', 'old Forge'),
    ('[28Dec2026 12:00:00.123] [Render thread/INFO] [net.minecraft.client.gui.components.ChatComponent/]: [System] [CHAT] Forge', 'Forge'),
    ('[12:00:00] [Render thread/INFO]: [System] [CHAT] vanilla', 'vanilla'),
    (HEAD + 'a mod writes [CHAT] here', None),
    (HEAD + '<Dev> says', None),
    ('\tat [CHAT] stack', None),
])
def test_what_is_chat(line, text):
    assert chat_text(line) == text


def test_long_lines_say_what_is_missing():
    assert shortened('x' * 500) == 'x' * 500
    assert shortened('x' * 501) == 'x' * 500 + ' [1 more characters]'

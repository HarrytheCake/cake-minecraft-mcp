"""What the recorder leaves behind, and what it says when something is missing. Needs ffmpeg and Windows' own C# compiler."""
import os
import shutil
import subprocess
import sys
from pathlib import Path

import pytest
from screen_recorder import CSC, Recorder

pytestmark = pytest.mark.skipif(not CSC.exists() or not shutil.which('ffmpeg'), reason='needs ffmpeg and csc')


@pytest.fixture
def recorder(tmp_path):
    made = Recorder(tmp_path / 'video.mp4', 64, 64, 2, 2)
    yield made
    made.abandon()


def ended() -> subprocess.Popen:
    return subprocess.Popen([sys.executable, '-c', ''], stdin=subprocess.PIPE)


def picture(recorder: Recorder, cell: int) -> None:
    """As if a window had been recorded for a second."""
    file = Path(recorder._folder.name) / f'{cell}-1.mkv'
    subprocess.run(['ffmpeg', '-v', 'error', '-f', 'lavfi', '-i', 'testsrc=s=64x64:d=1', str(file)], check=True)
    recorder._pictures.append((ended(), file, cell))


def sound(recorder: Recorder, process: int, data: bytes | None) -> None:
    file = Path(recorder._folder.name) / f'{process}.raw'
    if data is not None:
        file.write_bytes(data)
    recorder._sounds.append((ended(), file))


def test_nothing_is_left_after_an_error(recorder):
    recorder.listen(os.getpid())
    folder, process = Path(recorder._folder.name), recorder._sounds[0][0]
    assert process.poll() is None
    recorder.abandon()
    assert process.poll() is not None and not folder.exists()


def test_a_window_without_pictures_is_a_problem(recorder):
    picture(recorder, 0)
    recorder._pictures.append((ended(), Path(recorder._folder.name) / '1-2.mkv', 1))
    sound(recorder, 5, b'\1' * 192000)
    recorder.close()
    assert recorder.video.exists() and 'no pictures' in recorder.problem and '2' in recorder.problem


def test_a_window_that_was_replaced_is_none(recorder):
    recorder._pictures.append((ended(), Path(recorder._folder.name) / '0-9.mkv', 0))
    picture(recorder, 0)
    sound(recorder, 5, b'\1' * 192000)
    recorder.close()
    assert recorder.video.exists() and not recorder.problem
    assert recorder.rates(0, 0) == [0, 0]


def test_a_missing_sound_does_not_cost_the_video(recorder):
    picture(recorder, 0)
    sound(recorder, 5, b'\1' * 192000)
    sound(recorder, 6, None)
    assert recorder.loudness(6, 0, 1) == []
    recorder.close()
    assert recorder.video.exists() and recorder.problem == 'no sound from the processes 6'

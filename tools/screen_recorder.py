"""A black area on the screen for a grid of game windows, and a video of those windows with their sound. Windows only.

Only the windows it is told about are recorded, each by itself, and only what the games play: nothing else on the screen or the PC.
"""
from __future__ import annotations

import ctypes
import os
import subprocess
import tempfile
import threading
import time
from array import array
from ctypes import wintypes
from pathlib import Path

CSC = Path(os.environ.get('SystemRoot', 'C:/Windows')) / 'Microsoft.NET/Framework64/v4.0.30319/csc.exe'
NO_WINDOW = 0x08000000
BLACK = 1  # seconds at the beginning of the video before the first window
FPS = 30
MS = 48 * 4  # bytes of sound in a millisecond

user32 = ctypes.WinDLL('user32', use_last_error=True)
HANDLE, INT = wintypes.HANDLE, ctypes.c_int
for name, result, arguments in (
        ('CreateWindowExW', HANDLE, [wintypes.DWORD, wintypes.LPCWSTR, wintypes.LPCWSTR, wintypes.DWORD, INT, INT, INT, INT, HANDLE, HANDLE, HANDLE, ctypes.c_void_p]),
        ('SetWindowPos', INT, [HANDLE, HANDLE, INT, INT, INT, INT, wintypes.UINT]),
        ('GetMessageW', INT, [ctypes.c_void_p, HANDLE, wintypes.UINT, wintypes.UINT]), ('DispatchMessageW', ctypes.c_ssize_t, [ctypes.c_void_p]),
        ('PostThreadMessageW', INT, [wintypes.DWORD, wintypes.UINT, ctypes.c_size_t, ctypes.c_ssize_t]), ('DestroyWindow', INT, [HANDLE])):
    function = getattr(user32, name)
    function.restype, function.argtypes = result, arguments


def raise_quietly(window: int) -> None:
    """Before all other windows and the taskbar, for as long as it exists, without taking the keyboard."""
    user32.SetWindowPos(window, -1, 0, 0, 0, 0, 0x0001 | 0x0002 | 0x0010 | 0x4000)  # size, position, focus: unchanged; no waiting


class Backdrop:
    """A black rectangle on the screen. It never gets the keyboard."""

    def __init__(self, width: int, height: int):
        self._size, self._ready, self._thread = (width, height), threading.Event(), 0
        threading.Thread(target=self._run, daemon=True).start()
        self._ready.wait(5)

    def _run(self) -> None:
        self._thread = ctypes.WinDLL('kernel32').GetCurrentThreadId()
        window = user32.CreateWindowExW(0x08000000 | 0x80, 'STATIC', 'cake-minecraft-mcp', 0x80000000 | 0x10000000 | 0x4, 0, 0, *self._size, None, None, None, None)
        raise_quietly(window)
        self._ready.set()
        message = ctypes.create_string_buffer(64)
        while user32.GetMessageW(message, None, 0, 0) > 0:
            user32.DispatchMessageW(message)
        user32.DestroyWindow(window)

    def close(self) -> None:
        user32.PostThreadMessageW(self._thread, 0x12, 0, 0)


class Recorder:
    """`cells` places of one size, `columns` in a row. A cell is black until `show` names its window."""

    def __init__(self, video: Path, width: int, height: int, columns: int, cells: int):
        self.video, self.problem = video, ''
        self._size, self._columns, self._rows = (width, height), columns, -(-cells // columns)
        self._folder = tempfile.TemporaryDirectory(prefix='cake-minecraft-mcp-')
        self._sound_recorder = Path(self._folder.name) / 'record_sound.exe'
        subprocess.run([str(CSC), '-nologo', '-platform:x64', f'-out:{self._sound_recorder}', str(Path(__file__).with_name('record_sound.cs'))], check=True,
                       creationflags=NO_WINDOW, stdout=subprocess.DEVNULL)
        self._pictures: list[tuple[subprocess.Popen, Path, int]] = []
        self._sounds: list[tuple[subprocess.Popen, Path]] = []
        self.cut = 0.0  # seconds that are left out at the beginning
        self._begin, self._began = time.perf_counter(), time.time_ns() // 1000

    def now(self) -> float:
        """Seconds since the video's beginning."""
        return time.perf_counter() - self._begin

    def at(self, moment: float) -> float:
        """The same for a time in seconds since 1970."""
        return moment - self._began / 1e6

    def show(self, cell: int, window: int) -> None:
        """Windows' capture of this one window, so another program in front of it is never in the video. Each picture gets its real time."""
        file, (width, height) = Path(self._folder.name) / f'{cell}-{window}.mkv', self._size
        self._pictures.append((subprocess.Popen(
            ['ffmpeg', '-v', 'error', '-f', 'lavfi', '-i', f'gfxcapture=hwnd={window}:max_framerate={FPS}:capture_cursor=0:width={width}:height={height}',
             '-vf', f"hwdownload,format=bgra,setpts='(RTCTIME-{self._began})/(TB*1000000)'", '-fps_mode', 'passthrough', '-c:v', 'libx264', '-preset', 'ultrafast',
             '-crf', '14', '-threads', '1', '-pix_fmt', 'yuv420p', str(file)], stdin=subprocess.PIPE, stderr=subprocess.DEVNULL, creationflags=NO_WINDOW), file, cell))

    def listen(self, process: int) -> None:
        """One recording for each game: Windows leaves out processes that begin after the recording did."""
        file = Path(self._folder.name) / f'{process}.raw'
        self._sounds.append((subprocess.Popen([str(self._sound_recorder), str(process), str(file), str(int(self._begin * 10_000_000))], stdin=subprocess.PIPE,
                                              creationflags=NO_WINDOW, stdout=subprocess.DEVNULL), file))

    def loudness(self, process: int, begin: float, end: float) -> list[int]:
        """The peak of each millisecond of what this process has played between two times. Also during the recording."""
        try:
            with open(Path(self._folder.name) / f'{process}.raw', 'rb') as file:
                file.seek(max(0, round(begin * 1000)) * MS)
                found = array('h', (data := file.read(round((end - begin) * 1000) * MS))[:len(data) // MS * MS])
        except FileNotFoundError:  # its recording didn't start
            return []
        return [max(max(part), -min(part)) for n in range(0, len(found), MS // 2) if (part := found[n:n + MS // 2])]

    def rates(self, begin: float, end: float) -> list[int]:
        """Pictures a second of each cell between two times. After `close`."""
        found = [0] * (self._columns * self._rows)
        for cell, times in self._times:
            found[cell] += sum(begin <= one < end for one in times)
        return [round(one / (end - begin)) if end > begin else 0 for one in found]

    def close(self) -> None:
        """Ends the recording and writes the file."""
        seconds = self.now()
        for picture, _, _ in self._pictures:
            try:
                picture.communicate(b'q', timeout=10)
            except (OSError, subprocess.TimeoutExpired):  # ended with its window, or hangs
                picture.kill()
                picture.wait()
        for sound, _ in self._sounds:
            sound.stdin.close()
        silent = [file.stem for sound, file in self._sounds if self._failed(sound) or not file.exists() or not any(file.read_bytes())]
        self._sounds = [(sound, file) for sound, file in self._sounds if file.exists()]
        taken = [(file, cell, times) for _, file, cell in self._pictures if file.exists() and (times := self._times_of(file))]
        self._times = [(cell, times) for _, cell, times in taken]
        self.cut = max(0.0, min((times[0] for _, times in self._times), default=0) - BLACK)
        # A window may be replaced while its game loads, but each place must have had one with pictures
        dark = sorted({str(cell + 1) for _, _, cell in self._pictures} - {str(cell + 1) for cell, _ in self._times}, key=int)
        self.problem = self._put_together(taken, seconds) or '; '.join(
            [f'no pictures of the windows in the places {", ".join(dark)}'] * bool(dark) + [f'no sound from the processes {", ".join(silent)}'] * bool(silent))
        self._folder.cleanup()

    def abandon(self) -> None:
        """After an error: ends what still records and deletes its files. Nothing is left to do after `close`."""
        for process in [one[0] for one in self._pictures + self._sounds]:
            if process.poll() is None:
                process.kill()
                process.wait()
        self._folder.cleanup()

    @staticmethod
    def _failed(sound: subprocess.Popen) -> bool:
        try:
            return sound.wait(10) != 0
        except subprocess.TimeoutExpired:
            sound.kill()
            sound.wait()
            return True

    @staticmethod
    def _times_of(file: Path) -> list[float]:
        found = subprocess.run(['ffprobe', '-v', 'error', '-show_entries', 'packet=pts_time', '-of', 'csv=p=0', str(file)], capture_output=True, text=True,
                               creationflags=NO_WINDOW).stdout
        return [float(line.strip(',')) for line in found.split()]

    def _put_together(self, taken: list[tuple[Path, int, list]], seconds: float) -> str:
        width, height = self._size
        graph, last = [f'color=black:s={width * self._columns}x{height * self._rows}:r={FPS}:d={seconds:.2f}[at0]'], 0
        for last, (_, cell, _) in enumerate(taken, 1):
            graph.append(f'[at{last - 1}][{last - 1}:v]overlay={cell % self._columns * width}:{cell // self._columns * height}:eof_action=repeat[at{last}]')
        sounds = ''.join(f'[{len(taken) + n}:a]' for n in range(len(self._sounds)))
        graph.append(f'{sounds}amix=inputs={len(self._sounds)}:normalize=0,alimiter=limit=0.9:level=disabled,apad=whole_dur={seconds:.2f},atrim=start={self.cut:.3f},asetpts=PTS-STARTPTS[sound]')
        graph.append(f'[at{last}]trim=start={self.cut:.3f},setpts=PTS-STARTPTS[picture]')
        inputs = [part for file, _, _ in taken for part in ('-i', str(file))]
        inputs += [part for _, file in self._sounds for part in ('-f', 's16le', '-ar', '48000', '-ac', '2', '-i', str(file))]
        self.video.parent.mkdir(parents=True, exist_ok=True)
        done = subprocess.run(['ffmpeg', '-v', 'error', '-y', '-copyts', *inputs, '-filter_complex', ';'.join(graph), '-map', '[picture]', '-map', '[sound]',
                               '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '20', '-pix_fmt', 'yuv420p', '-c:a', 'aac', '-b:a', '192k', '-t', f'{seconds - self.cut:.2f}',
                               '-movflags', '+faststart', str(self.video)], capture_output=True, creationflags=NO_WINDOW)
        return done.stderr.decode(errors='replace')[-500:]

"""Windows. A process ID alone never identifies a process: Windows reuses them."""
import ctypes
import msvcrt
import os
import re
import subprocess
import sys
import time
from ctypes import wintypes
from pathlib import Path
from typing import BinaryIO

QUERY, TERMINATE, SYNCHRONIZE = 0x1000, 0x0001, 0x100000
STILL_RUNNING = 0x102
EPOCH_1601_MS = 11_644_473_600_000
SAME_START_MS = 5_000  # Java reports its own start slightly later than Windows does

kernel32 = ctypes.WinDLL('kernel32', use_last_error=True)
kernel32.OpenProcess.restype = wintypes.HANDLE
kernel32.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
kernel32.CloseHandle.argtypes = [wintypes.HANDLE]
kernel32.WaitForSingleObject.argtypes = [wintypes.HANDLE, wintypes.DWORD]
kernel32.TerminateProcess.argtypes = [wintypes.HANDLE, wintypes.UINT]
kernel32.GetExitCodeProcess.argtypes = [wintypes.HANDLE, ctypes.POINTER(ctypes.c_int32)]
kernel32.CreateFileW.restype = wintypes.HANDLE
kernel32.CreateFileW.argtypes = [wintypes.LPCWSTR, wintypes.DWORD, wintypes.DWORD, wintypes.LPVOID, wintypes.DWORD,
                                 wintypes.DWORD, wintypes.HANDLE]
kernel32.GetProcessTimes.argtypes = [wintypes.HANDLE] + [ctypes.POINTER(wintypes.FILETIME)] * 4


user32 = ctypes.WinDLL('user32', use_last_error=True)
WINDOW_CALLBACK = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
user32.EnumWindows.argtypes = [WINDOW_CALLBACK, wintypes.LPARAM]
user32.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]
user32.IsWindowVisible.argtypes = [wintypes.HWND]
user32.GetForegroundWindow.restype = wintypes.HWND
user32.SetWindowPos.argtypes = [wintypes.HWND, wintypes.HWND] + [ctypes.c_int] * 4 + [wintypes.UINT]
BOTTOM = 1
# neither size, place nor focus change, and a window that doesn't answer can't hold us up
ONLY_ORDER = 0x0001 | 0x0002 | 0x0010 | 0x4000
GENERIC_READ, OPEN_EXISTING, INVALID_HANDLE = 0x80000000, 3, ctypes.c_void_p(-1).value
SHARE_ALL = 0x1 | 0x2 | 0x4  # others may read, write, and also rename or delete, which Python's own open() prevents


def _started_ms(handle) -> int | None:
    if kernel32.WaitForSingleObject(handle, 0) != STILL_RUNNING:
        return None
    times = [wintypes.FILETIME() for _ in range(4)]
    if not kernel32.GetProcessTimes(handle, *map(ctypes.byref, times)):
        return None
    return ((times[0].dwHighDateTime << 32) + times[0].dwLowDateTime) // 10_000 - EPOCH_1601_MS


def process_started_ms(pid: int) -> int | None:
    """When the process started, or None if it isn't running."""
    handle = kernel32.OpenProcess(QUERY | SYNCHRONIZE, False, pid)
    if not handle:
        return None
    try:
        return _started_ms(handle)
    finally:
        kernel32.CloseHandle(handle)


def is_same_process(pid: int, started_ms: int) -> bool:
    actual = process_started_ms(pid)
    return actual is not None and abs(actual - started_ms) <= SAME_START_MS


def end_process(pid: int, started_ms: int) -> bool:
    """Ends exactly this process. Returns False, and ends nothing, if the ID now belongs to another one."""
    handle = kernel32.OpenProcess(QUERY | SYNCHRONIZE | TERMINATE, False, pid)
    if not handle:
        return False
    try:
        # checked and ended through one handle, so the ID can't change hands in between
        actual = _started_ms(handle)
        if actual is None or abs(actual - started_ms) > SAME_START_MS:
            return False
        kernel32.TerminateProcess(handle, 1)
        return kernel32.WaitForSingleObject(handle, 5_000) != STILL_RUNNING
    finally:
        kernel32.CloseHandle(handle)


class Watch:
    """Keeps a process's exit code readable after its end. While this is open, the ID isn't used again."""

    def __init__(self, handle):
        self._handle = handle
        self._exit_code = None

    def exit_code(self) -> int | None:
        """None while the process runs."""
        if self._exit_code is None and self._handle and kernel32.WaitForSingleObject(self._handle, 0) != STILL_RUNNING:
            code = ctypes.c_int32()  # Java's exit code -1 shows as -1
            kernel32.GetExitCodeProcess(self._handle, ctypes.byref(code))
            self._exit_code = code.value
        return self._exit_code

    def close(self) -> None:
        self.exit_code()
        handle, self._handle = self._handle, None
        if handle:
            kernel32.CloseHandle(handle)


def watch_process(pid: int, started_ms: int) -> Watch | None:
    """None if this process isn't running any more."""
    handle = kernel32.OpenProcess(QUERY | SYNCHRONIZE, False, pid)
    if not handle:
        return None
    actual = _started_ms(handle)
    if actual is None or abs(actual - started_ms) > SAME_START_MS:
        kernel32.CloseHandle(handle)
        return None
    return Watch(handle)


def start_in_own_console(command: list[str], **options) -> subprocess.Popen:
    """Like Popen, with a console of its own that has no window."""
    # Some programs start us so that Ctrl+C is ignored, and children inherit that: end_own_console couldn't ask them
    kernel32.SetConsoleCtrlHandler(None, False)
    return subprocess.Popen(command_line(command), creationflags=subprocess.CREATE_NO_WINDOW, **options)


def end_own_console(child: subprocess.Popen, patience_s: float) -> None:
    """Ends a process started with start_in_own_console and all others in its console: first with Ctrl+C, then by force.

    A Gradle daemon has left the console it was started from, so it stays. taskkill /T would end it too.
    """
    if child.poll() is not None:
        return
    asked = subprocess.run([sys.executable, '-m', 'cake_minecraft_mcp.system.windows_console', str(child.pid)],
                           stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True,
                           creationflags=subprocess.CREATE_NO_WINDOW)
    others = [tuple(map(int, line.split())) for line in asked.stdout.splitlines()]
    end = time.monotonic() + patience_s
    while time.monotonic() < end and any(is_same_process(*other) for other in others):
        time.sleep(0.05)
    for other in others:
        end_process(*other)
    if child.poll() is None:
        child.kill()
    child.wait(timeout=10)


def send_new_windows_back(pid: int, started_ms: int, seen: set[int]) -> None:
    """Puts this process's windows behind all others, each one once. The one in use stays: the author clicked it."""
    if not is_same_process(pid, started_ms):
        return
    found = []

    def note(window, _):
        owner = wintypes.DWORD()
        user32.GetWindowThreadProcessId(window, ctypes.byref(owner))
        if owner.value == pid and window not in seen and user32.IsWindowVisible(window):
            found.append(window)
        return True

    user32.EnumWindows(WINDOW_CALLBACK(note), 0)
    for window in found:
        seen.add(window)
        if window != user32.GetForegroundWindow():
            user32.SetWindowPos(window, BOTTOM, 0, 0, 0, 0, ONLY_ORDER)


class _MemoryStatus(ctypes.Structure):
    _fields_ = [('length', ctypes.c_uint32), ('load', ctypes.c_uint32)] + [
        (name, ctypes.c_uint64) for name in ('total', 'free', 'total_page', 'free_page', 'total_virtual', 'free_virtual', 'extended')]


def free_memory() -> int:
    """Bytes that programs can still get: of physical memory, and of what Windows lets all programs reserve together."""
    status = _MemoryStatus(length=ctypes.sizeof(_MemoryStatus))
    if not kernel32.GlobalMemoryStatusEx(ctypes.byref(status)):
        raise ctypes.WinError()
    return min(status.free, status.free_page)  # programs crash at either limit


def open_shared(path: Path) -> BinaryIO:
    """Opens a file for reading without getting in the way of a program that writes, renames or deletes it."""
    handle = kernel32.CreateFileW(str(path), GENERIC_READ, SHARE_ALL, None, OPEN_EXISTING, 0, None)
    if handle == INVALID_HANDLE:
        raise ctypes.WinError(ctypes.get_last_error())
    return os.fdopen(msvcrt.open_osfhandle(handle, os.O_RDONLY | os.O_BINARY), 'rb')


def command_line(command: list[str]) -> list[str] | str:
    """What Popen needs to pass these arguments on unchanged. ValueError if that's impossible."""
    if not command[0].lower().endswith(('.bat', '.cmd')):
        return command
    # cmd.exe runs these. Without quotes, characters such as ( & ^ in a path would mean something to it
    line = ' '.join(f'"{part}"' for part in command)
    if '"' in ''.join(command) or re.search('%[^%]+%', line):
        raise ValueError('the project path and gradle can\'t contain " or two %')
    return line

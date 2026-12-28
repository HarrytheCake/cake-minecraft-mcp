"""Windows. A process ID alone never identifies a process: Windows reuses them."""
import ctypes
import re
import subprocess
from ctypes import wintypes

QUERY, TERMINATE, SYNCHRONIZE = 0x1000, 0x0001, 0x100000
STILL_RUNNING = 0x102
EPOCH_1601_MS = 11_644_473_600_000
SAME_START_MS = 5_000  # Java reports its own start slightly later than Windows does

POPEN_OPTIONS = {'creationflags': subprocess.CREATE_NO_WINDOW}

kernel32 = ctypes.WinDLL('kernel32', use_last_error=True)
kernel32.OpenProcess.restype = wintypes.HANDLE
kernel32.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
kernel32.CloseHandle.argtypes = [wintypes.HANDLE]
kernel32.WaitForSingleObject.argtypes = [wintypes.HANDLE, wintypes.DWORD]
kernel32.TerminateProcess.argtypes = [wintypes.HANDLE, wintypes.UINT]
kernel32.GetProcessTimes.argtypes = [wintypes.HANDLE] + [ctypes.POINTER(wintypes.FILETIME)] * 4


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


def end_own_tree(child: subprocess.Popen) -> None:
    """Ends a process we started ourselves, with its children."""
    if child.poll() is None:
        subprocess.run(['taskkill', '/T', '/F', '/PID', str(child.pid)], capture_output=True)
        child.wait(timeout=10)


class _MemoryStatus(ctypes.Structure):
    _fields_ = [('length', ctypes.c_uint32), ('load', ctypes.c_uint32)] + [
        (name, ctypes.c_uint64) for name in ('total', 'free', 'total_page', 'free_page', 'total_virtual', 'free_virtual', 'extended')]


def free_memory() -> int:
    """Bytes of physical memory that programs can still get."""
    status = _MemoryStatus(length=ctypes.sizeof(_MemoryStatus))
    if not kernel32.GlobalMemoryStatusEx(ctypes.byref(status)):
        raise ctypes.WinError()
    return status.free


def command_line(command: list[str]) -> list[str] | str:
    if not command[0].lower().endswith(('.bat', '.cmd')):
        return command
    # cmd.exe runs these. Without quotes, characters such as ( & ^ in a path would mean something to it
    line = ' '.join(f'"{part}"' for part in command)
    if '"' in ''.join(command) or re.search('%[^%]+%', line):
        raise ValueError('the project path and gradle can\'t contain " or two %')
    return line

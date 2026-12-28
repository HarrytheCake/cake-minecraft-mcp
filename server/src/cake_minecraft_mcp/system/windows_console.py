"""Sends Ctrl+C to everything in another process's console: python -m cake_minecraft_mcp.system.windows_console <pid>

This needs a process of its own, because a process has only one console and would give up its own. Prints the ID and
start time of each process in that console, so the caller can end those that don't listen.
"""
import ctypes
import os
import sys

from .windows import process_started_ms

CTRL_C = 0


def main(pid: int) -> int:
    kernel32 = ctypes.WinDLL('kernel32', use_last_error=True)
    kernel32.FreeConsole()
    if not kernel32.AttachConsole(pid):
        return 1  # it has ended
    kernel32.SetConsoleCtrlHandler(None, True)  # not for this process
    ids = (ctypes.c_uint32 * 256)()
    for i in range(min(kernel32.GetConsoleProcessList(ids, len(ids)), len(ids))):
        if ids[i] != os.getpid() and (started_ms := process_started_ms(ids[i])):
            print(ids[i], started_ms)
    sys.stdout.flush()
    kernel32.GenerateConsoleCtrlEvent(CTRL_C, 0)
    kernel32.FreeConsole()
    return 0


if __name__ == '__main__':
    sys.exit(main(int(sys.argv[1])))

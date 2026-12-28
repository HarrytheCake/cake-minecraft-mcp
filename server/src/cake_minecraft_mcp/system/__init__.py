"""Everything that depends on the operating system. Other modules import only from here.

To add a system, write a module next to windows.py with these names and add it below:

process_started_ms(pid) -> int | None   when it started, in ms since 1970; None if it isn't running
is_same_process(pid, started_ms) -> bool
end_process(pid, started_ms) -> bool    ends exactly this process, or nothing and returns False
watch_process(pid, started_ms) -> Watch | None   exit_code() is None while it runs, close() when done
free_memory() -> int                    bytes that programs can still get
open_shared(path) -> BinaryIO            for reading, while another program writes, renames or deletes the file
command_line(command) -> list | str     for Popen; ValueError if an argument can't be passed on safely
start_in_own_console(command, **options) -> Popen   without a window, and so that the next function can ask it to end
end_own_console(child, patience_s)      ends it and what still belongs to it, first gently. Not what has left it, such as
                                        a Gradle daemon
send_new_windows_back(pid, started_ms, seen)   puts its windows behind all others, each one once; `seen` remembers them
"""
import sys

from ..client import BridgeError

if sys.platform == 'win32':
    from .windows import (command_line, end_own_console, end_process, free_memory, is_same_process,
                          open_shared, process_started_ms, send_new_windows_back, start_in_own_console, watch_process)
else:
    def _not_supported(*args):
        raise BridgeError('SYSTEM_NOT_SUPPORTED', f'The launcher only works on Windows so far, not on {sys.platform}.')

    command_line = end_own_console = end_process = free_memory = is_same_process = open_shared = _not_supported
    process_started_ms = send_new_windows_back = start_in_own_console = watch_process = _not_supported

__all__ = ['command_line', 'end_own_console', 'end_process', 'free_memory', 'is_same_process', 'open_shared',
           'process_started_ms', 'send_new_windows_back', 'start_in_own_console', 'watch_process']

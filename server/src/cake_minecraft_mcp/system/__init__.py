"""Everything that depends on the operating system. Other modules import only from here.

To add a system, write a module next to windows.py with these names and add it below:

process_started_ms(pid) -> int | None   when it started, in ms since 1970; None if it isn't running
is_same_process(pid, started_ms) -> bool
end_process(pid, started_ms) -> bool    ends exactly this process, or nothing and returns False
end_own_tree(child)                     ends a Popen of ours with its children
free_memory() -> int                    bytes that programs can still get
command_line(command) -> list | str     for Popen; ValueError if an argument can't be passed on safely
POPEN_OPTIONS                           extra arguments for Popen, for example to open no console window
"""
import sys

from ..client import BridgeError

if sys.platform == 'win32':
    from .windows import (POPEN_OPTIONS, command_line, end_own_tree, end_process, free_memory, is_same_process,
                          process_started_ms)
else:
    def _not_supported(*args):
        raise BridgeError('SYSTEM_NOT_SUPPORTED', f'The launcher only works on Windows so far, not on {sys.platform}.')

    command_line = end_own_tree = end_process = free_memory = is_same_process = process_started_ms = _not_supported
    POPEN_OPTIONS = {}

__all__ = ['POPEN_OPTIONS', 'command_line', 'end_own_tree', 'end_process', 'free_memory', 'is_same_process',
           'process_started_ms']

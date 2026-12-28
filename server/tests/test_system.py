import subprocess
import sys
import time

import pytest

# as if this were another system; the standard library has to load as itself first
OTHER = """
import sys, subprocess, tempfile, json, tomllib, http.client, ctypes
from pathlib import Path
sys.platform = {platform!r}
from cake_minecraft_mcp import probe
root = Path(sys.argv[1])
(root / 'agent.jar').write_bytes(b'')
(root / 'x.toml').write_text('project = "."\\ngradle = ["gradlew"]\\ntask = ":runClient"\\nmc_version = "1.20.4"\\n'
                             'loader = "fabric"\\nnames = "mojang"\\ngradle_java = "jdk"\\nrun_dir = "run"\\n')
sys.exit(probe.main([str(root / 'x.toml'), '--agent', str(root / 'agent.jar'), '--home', str(root / 'home')]))
"""


@pytest.mark.parametrize('platform', ['linux', 'darwin'])
def test_other_systems_get_a_clear_answer(tmp_path, platform):
    result = subprocess.run([sys.executable, '-c', OTHER.format(platform=platform), str(tmp_path)],
                            capture_output=True, text=True)
    assert result.returncode == 1, result.stderr
    assert 'SYSTEM_NOT_SUPPORTED' in result.stdout and platform in result.stdout
    assert not (tmp_path / 'home').exists()


windows_only = pytest.mark.skipif(sys.platform != 'win32', reason='Windows')

BUILD = """
import signal, subprocess, sys, time
from pathlib import Path
folder, stubborn = Path(sys.argv[1]), sys.argv[2] == 'stubborn'
if stubborn:
    signal.signal(signal.SIGINT, signal.SIG_IGN)
# not the venv's python.exe: that starts the real one, for which Windows would open a terminal window
daemon = subprocess.Popen([sys._base_executable, '-c', 'import time; time.sleep(60)'], creationflags=subprocess.DETACHED_PROCESS)
(folder / 'pids').write_text(f'{__import__("os").getpid()} {daemon.pid}')
(folder / 'ready').touch()
try:
    time.sleep(60)
except KeyboardInterrupt:
    (folder / 'asked').touch()
"""


@windows_only
@pytest.mark.parametrize('manner', ['polite', 'stubborn'])
def test_ends_only_what_shares_our_console(tmp_path, manner):
    """A Gradle daemon has left the console. It may serve other builds, so it has to stay."""
    from cake_minecraft_mcp.system import end_own_console, end_process, process_started_ms, start_in_own_console
    (tmp_path / 'build.py').write_text(BUILD)
    (tmp_path / 'gradlew.bat').write_text(f'@"{sys.executable}" "%~dp0build.py" %*\n')
    child = start_in_own_console([str(tmp_path / 'gradlew.bat'), str(tmp_path), manner], stdin=subprocess.DEVNULL,
                                 stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    while not (tmp_path / 'ready').exists():
        time.sleep(0.05)
    build, daemon = map(int, (tmp_path / 'pids').read_text().split())
    daemon_started = process_started_ms(daemon)
    try:
        begin = time.monotonic()
        end_own_console(child, 1 if manner == 'stubborn' else 20)
        assert time.monotonic() - begin < 10
        assert child.poll() is not None and process_started_ms(build) is None
        assert (tmp_path / 'asked').exists() == (manner == 'polite')
        assert process_started_ms(daemon) == daemon_started
        end_own_console(child, 1)  # nothing left to do
    finally:
        end_process(daemon, daemon_started)


@windows_only
@pytest.mark.parametrize('code', [0, 259, -1])  # 259 also means "still running" to one Windows function
def test_a_watched_process_tells_how_it_ended(code):
    from cake_minecraft_mcp.system import process_started_ms, watch_process
    child = subprocess.Popen([sys._base_executable, '-c', f'import sys; sys.stdin.read(); sys.exit({code})'], stdin=subprocess.PIPE)
    started = process_started_ms(child.pid)
    assert watch_process(child.pid, started - 3_600_000) is None  # the ID belongs to another process now
    watch = watch_process(child.pid, started)
    assert watch.exit_code() is None
    child.stdin.close()
    child.wait()
    assert watch.exit_code() == code
    watch.close()
    assert watch_process(child.pid, started) is None


WINDOWS = """
import ctypes, os, sys, time
from ctypes import wintypes
user32 = ctypes.WinDLL('user32')
user32.CreateWindowExW.restype = wintypes.HWND
user32.CreateWindowExW.argtypes = [wintypes.DWORD, wintypes.LPCWSTR, wintypes.LPCWSTR, wintypes.DWORD] + [ctypes.c_int] * 4 + [
    wintypes.HWND, wintypes.HMENU, wintypes.HINSTANCE, wintypes.LPVOID]
def window():  # a pixel outside every screen, which never takes the focus and isn't in the taskbar
    return user32.CreateWindowExW(0x08000080, 'STATIC', 'test', 0x90000000, -32000, -32000, 1, 1, None, None, None, None)
print(window(), os.getpid(), flush=True)
message = wintypes.MSG()
begin = time.monotonic()
while time.monotonic() - begin < 30:
    while user32.PeekMessageW(ctypes.byref(message), None, 0, 0, 1):
        user32.DispatchMessageW(ctypes.byref(message))
    time.sleep(0.01)
"""


@windows_only
def test_new_windows_go_behind_the_others_once(tmp_path):
    """Once only: afterwards the author decides where the window is."""
    import ctypes
    from cake_minecraft_mcp.system import process_started_ms, send_new_windows_back
    user32 = ctypes.WinDLL('user32')
    user32.SetWindowPos.argtypes = [ctypes.c_void_p] * 2 + [ctypes.c_int] * 4 + [ctypes.c_uint]
    user32.GetWindow.restype, user32.GetWindow.argtypes = ctypes.c_void_p, [ctypes.c_void_p, ctypes.c_uint]
    children = [subprocess.Popen([sys.executable, '-c', WINDOWS], stdout=subprocess.PIPE, text=True) for _ in range(2)]

    def above(upper, lower):
        at = upper
        while at := user32.GetWindow(at, 2):  # the next one below
            if at == lower:
                return True
        return False

    try:
        (author, _), (game, pid) = (map(int, child.stdout.readline().split()) for child in children)
        user32.SetWindowPos(author, 1, 0, 0, 0, 0, 0x13)  # to the bottom, so the game's is above it
        assert above(game, author)
        front, seen = user32.GetForegroundWindow(), set()
        send_new_windows_back(pid, process_started_ms(pid) + 60_000, seen)  # another process that had this ID
        assert above(game, author) and not seen
        send_new_windows_back(pid, process_started_ms(pid), seen)
        end = time.monotonic() + 5
        while not above(author, game) and time.monotonic() < end:
            time.sleep(0.02)
        assert above(author, game)
        assert user32.GetForegroundWindow() == front
        user32.SetWindowPos(author, 1, 0, 0, 0, 0, 0x13)  # the author wants to see the game
        assert above(game, author)
        send_new_windows_back(pid, process_started_ms(pid), seen)
        time.sleep(0.2)
        assert above(game, author)
    finally:
        for child in children:
            child.kill()


@windows_only
@pytest.mark.parametrize('physical, reservable, free', [(9, 4, 4), (3, 20, 3)])
def test_free_memory_is_what_programs_can_still_reserve(monkeypatch, physical, reservable, free):
    """With 10 GB of memory free, programs still crash once everything reserved reaches Windows' limit."""
    from cake_minecraft_mcp.system import windows

    def fill(status):
        status._obj.free, status._obj.free_page = physical << 30, reservable << 30
        return 1
    monkeypatch.setattr(windows, 'kernel32', type('Kernel', (), {'GlobalMemoryStatusEx': staticmethod(fill)}))
    assert windows.free_memory() == free << 30

"""A stand-in for Gradle plus the game. FAKE_MODE, or a file fake_mode in the project, chooses how it behaves."""
import json
import os
import signal
import struct
import subprocess
import sys
import threading
import time
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from cake_minecraft_mcp.system import process_started_ms

mode = Path('fake_mode').read_text() if Path('fake_mode').exists() else os.environ.get('FAKE_MODE', '')
folder = Path(os.environ['CAKE_MINECRAFT_MCP_SESSION'])
if mode in ('gradle_hangs', 'gradle_stuck') and not os.environ.get('FAKE_CHILD'):  # Gradle still works after the game
    if mode == 'gradle_stuck':
        signal.signal(signal.SIGINT, signal.SIG_IGN)
    subprocess.run([sys.executable, __file__, *sys.argv[1:]], env=dict(os.environ) | {'FAKE_CHILD': '1'})
    (folder / 'gradle_pid').write_text(str(os.getpid()))
    try:
        time.sleep(60)
    except KeyboardInterrupt:
        (folder / 'gradle_was_asked').touch()
    sys.exit(0)
(folder / 'seen.json').write_text(json.dumps({'args': sys.argv, 'env': dict(os.environ), 'cwd': os.getcwd()}))
if mode == 'build_failed':
    print('error: cannot find symbol\n\nBUILD FAILED in 1s', flush=True)
    sys.exit(1)
session = json.loads((folder / 'session.json').read_text())
if mode == 'agent_off':  # the game runs, the agent doesn't
    me = {'pid': os.getpid(), 'started_ms': process_started_ms(os.getpid())}
    (folder / 'error.json').write_text(json.dumps(me | {'code': 'NOT_ON_THIS_VERSION', 'message': 'There is no names file.'}))
    time.sleep(60)
done = threading.Event()
started = time.time()
first_stop = 0.0


def crash(report: bool = True, name: str = 'crash-reports/crash-2026-12-28_12.00.00-client.txt') -> None:
    """What the game and then Gradle leave behind."""
    if report:
        path = Path('run') / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text('---- Minecraft Crash Report ----\n// Oops.\n\nTime: 2026-12-28 12:00:00\nDescription: Ticking stand-in\n\n'
                        'java.lang.IllegalStateException: \u51fa\u9519\n' + '\tat a.b.C(D.java:1)\n' * 100, encoding='utf-8')
    print("Execution failed for task ':x:runClient'.\n> Process 'command 'java.exe'' finished with non-zero exit value -1"
          '\n\nBUILD FAILED in 9s', flush=True)


print('> Task :x:runClient', flush=True)
if mode in ('crash_loading', 'crash_loading_silent', 'jvm_crash'):  # before the agent is active
    crash(mode != 'crash_loading_silent', 'hs_err_pid77.log' if mode == 'jvm_crash' else 'crash-reports/crash-1-fml.txt')
    sys.exit(1)
if mode == 'crash_window':  # the loader shows the crash in a window and waits for a click
    crash()
    time.sleep(60)
if mode == 'closed_loading':
    sys.exit(0)
if mode == 'slow_start':
    time.sleep(60)
screen = 'TitleScreen'
SAVES = ('world', 'singleplayer_unknown', 'status_fails', 'busy_then_saves')  # needs 2 s to close


def picture(n: int, colour: int, width: int) -> dict:
    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))
    path = folder / f'picture-{n}.png'
    path.write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, 2, 8, 0, 0, 0, 0))
                     + chunk(b'IDAT', zlib.compress((b'\0' + bytes([colour]) * width) * 2)) + chunk(b'IEND', b''))
    return {'path': str(path), 'width': width, 'height': 2}


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        global screen, first_stop
        ok = self.headers['Authorization'] == 'Bearer ' + session['token']
        op = self.path.removeprefix('/v1/')
        args = json.loads(self.rfile.read(int(self.headers.get('Content-Length', 0))) or '{}')
        reply = {'protocol': 1, 'ok': True, 'result': {}}
        if mode == 'crosstalk' and (folder.parent / 'clicked').exists():
            screen = 'OptionsScreen'
        if op == 'status':
            age = time.time() - started
            state = 'starting' if age < 0.4 else 'in_world' if mode in ('world', 'world_stuck') else 'title'
            reply['result'] = {'state': state, 'screen': screen, 'singleplayer': False}
            if mode == 'crash_ready':
                if age > 0.3:
                    crash()
                    os._exit(255)
                reply['result']['state'] = 'starting'
            if mode == 'noisy' and age > 1.5 and not (folder / 'noise').exists():
                (folder / 'noise').touch()
                print('[12:00:00] [Render thread/ERROR] (stand-in) no texture', flush=True)
            if mode == 'partly':
                reply['result']['not_available'] = [{'operation': 'screenshot', 'why': 'No name for it.'}]
            if mode.startswith('unknown') and (mode != 'unknown_then_title' or age < 1.5):
                reply['result'] |= {'state': 'unknown', 'screen': None, 'singleplayer': None}
            if mode == 'singleplayer_unknown':
                reply['result']['singleplayer'] = None
            if mode in ('no_stop', 'unknown_no_stop'):
                reply['result']['not_available'] = [{'operation': 'stop', 'why': 'client.stop is missing.'}]
            if mode == 'status_fails' and age > 1:
                reply = {'protocol': 1, 'ok': False, 'error': {'code': 'INTERNAL', 'message': 'A mod broke the screen.'}}
            if mode == 'hung' and age > 2:
                reply = {'protocol': 1, 'ok': False, 'error': {'code': 'GAME_NOT_RESPONDING', 'message': 'It may be frozen.'}}
        elif op == 'click':
            before = {'state': 'title', 'screen': screen, 'singleplayer': False}
            if (args['x'], args['y']) == (326, 404) and mode != 'dead_mouse' or mode == 'jumpy':
                screen = 'OptionsScreen'
                if mode == 'crosstalk':
                    (folder.parent / 'clicked').touch()
            reply['result'] = {'before': before, 'after': before | {'state': 'menu', 'screen': screen}}
            if mode == 'crash' and screen == 'OptionsScreen':
                threading.Timer(0.1, os._exit, [1]).start()
        elif op == 'window':
            reply['result'] = {'width': 4, 'height': 2}
        elif op == 'screenshot':
            shown = screen == 'OptionsScreen' and mode != 'same_picture'
            reply['result'] = picture(int(shown), 200 if shown else 100, 5 if mode == 'wrong_size' else 4)
        elif op == 'stop' and mode == 'hung':
            reply = {'protocol': 1, 'ok': False, 'error': {'code': 'GAME_NOT_RESPONDING', 'message': 'It may be frozen.'}}
        elif op == 'stop' and mode == 'busy_then_saves' and time.time() - (first_stop := first_stop or time.time()) < 1.5:
            reply = {'protocol': 1, 'ok': False, 'error': {'code': 'GAME_NOT_RESPONDING', 'message': 'It is loading.'}}
        elif op == 'stop' and mode in ('no_stop', 'no_stop_unannounced', 'unknown_no_stop'):
            (folder / 'asked_to_stop').touch()
            reply = {'protocol': 1, 'ok': False, 'error': {'code': 'NOT_ON_THIS_VERSION', 'message': 'client.stop is missing.'}}
        elif op == 'stop' and mode not in ('frozen', 'world_stuck'):
            (folder / 'asked_to_stop').touch()
            if mode == 'crash_on_stop':
                crash()
            threading.Timer(2 if mode in SAVES else 0.1, done.set).start()
        elif op in ('crash', 'crash_silently', 'close'):  # in the middle of a call
            if op != 'close':
                crash(op == 'crash')
            threading.Timer(0.5, os._exit, [0 if op == 'close' else 255]).start()
            self.connection.close()
            return
        elif op == 'click_refused':
            reply = {'protocol': 1, 'ok': False, 'error': {'code': 'CLICK_REFUSED', 'message': 'The library refused it.'}}
        elif op == 'garbage':
            reply = {'protocol': 1, 'ok': False}
        elif op == 'refuse':
            reply = {'protocol': 1, 'ok': False, 'error': {'code': 'NOT_IN_WORLD', 'message': 'Open a world first.'}}
        data = json.dumps(reply).encode()
        self.send_response(200 if ok else 401)
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):
        pass


server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
threading.Thread(target=server.serve_forever, daemon=True).start()
pid = os.getpid()
info = {'protocol': 1, 'game_id': session['game_id'], 'port': server.server_port, 'pid': pid,
        'started_ms': process_started_ms(pid) - (3_600_000 if mode == 'wrong_start' else 0)}
(folder / 'game.json.tmp').write_text(json.dumps(info))
os.replace(folder / 'game.json.tmp', folder / 'game.json')
done.wait(1.5 if mode == 'closed_by_hand' else 60)
if mode == 'crash_on_stop':
    sys.exit(255)
if mode == 'bad_exit':
    sys.exit(3)

"""A stand-in for Gradle plus the game. FAKE_MODE chooses how it behaves."""
import json
import os
import struct
import sys
import threading
import time
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from cake_minecraft_mcp.process import process_started_ms

mode = os.environ.get('FAKE_MODE', '')
folder = Path(os.environ['CAKE_MINECRAFT_MCP_SESSION'])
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
screen = 'TitleScreen'


def picture(n: int, colour: int, width: int) -> dict:
    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))
    path = folder / f'picture-{n}.png'
    path.write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, 2, 8, 0, 0, 0, 0))
                     + chunk(b'IDAT', zlib.compress((b'\0' + bytes([colour]) * width) * 2)) + chunk(b'IEND', b''))
    return {'path': str(path), 'width': width, 'height': 2}


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        global screen
        ok = self.headers['Authorization'] == 'Bearer ' + session['token']
        op = self.path.removeprefix('/v1/')
        args = json.loads(self.rfile.read(int(self.headers.get('Content-Length', 0))) or '{}')
        reply = {'protocol': 1, 'ok': True, 'result': {}}
        if mode == 'crosstalk' and (folder.parent / 'clicked').exists():
            screen = 'OptionsScreen'
        if op == 'status':
            state = 'starting' if time.time() - started < 0.4 else 'title'
            reply['result'] = {'state': state, 'screen': screen, 'singleplayer': False}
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
        elif op == 'stop' and mode != 'frozen':
            threading.Timer(0.1, done.set).start()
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
if mode == 'bad_exit':
    sys.exit(3)

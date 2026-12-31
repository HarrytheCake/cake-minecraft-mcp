"""A stand-in for Gradle plus the game. FAKE_MODE, or a file fake_mode in the project, chooses how it behaves.

The game has a real state: screens that change, a world whose time goes on, and a log. The commands of `World` below let a
test change that state through the bridge.
"""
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
agent = [arg for arg in sys.argv if arg.startswith('-javaagent:')]  # only in a start without Gradle
folder = Path(agent[0].split('=', 1)[1] if agent else os.environ['CAKE_MINECRAFT_MCP_SESSION'])
RUN = Path('.' if agent else 'run')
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
        path = RUN / name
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
if mode.startswith('mods_refused'):  # Fabric says it and waits in a window, or ends
    print('[main/ERROR] (FabricLoader) Incompatible mods found!\n\nnet.fabricmc.loader.impl.FormattedException: Some of your mods are '
          'incompatible!\n\t - Install mezz_config, any version.\n\tat a.b.C(D.java:1)', flush=True)
    time.sleep(60 if mode == 'mods_refused' else 0)
    crash(False)
    sys.exit(1)
if mode == 'closed_loading':
    sys.exit(0)
if mode == 'slow_start':
    time.sleep(60)
SAVES = ('world', 'singleplayer_unknown', 'status_fails', 'busy_then_saves')  # needs 2 s to close


def picture(n: int, colour: int, width: int) -> dict:
    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data))
    path = folder / f'picture-{n}.png'
    path.write_bytes(b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', width, 2, 8, 0, 0, 0, 0))
                     + chunk(b'IDAT', zlib.compress((b'\0' + bytes([colour]) * width) * 2)) + chunk(b'IEND', b''))
    return {'path': str(path), 'width': width, 'height': 2}


class Refused(Exception):
    pass


BUTTONS = {  # GUI coordinates; what a click opens, or None
    'TitleScreen': [('Singleplayer', 63, 130, 'SelectWorldScreen'), ('Realms', 63, 160, None), ('Options...', 63, 192, 'OptionsScreen'),
                    ('Twin', 200, 10, None), ('Twin', 200, 40, None)],
    'OptionsScreen': [('Done', 100, 200, 'back')],
    'PauseScreen': [('Back to Game', 100, 50, 'back')],
}
KEYS = {'key.inventory': 'InventoryScreen', 'key.advancements': 'AdvancementsScreen', 'key.jump': None}


class Log:
    """logs/latest.log as Fabric 1.20.4 writes it."""

    def __init__(self):
        self.path = RUN / 'logs/latest.log'
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.path.write_bytes(b'')
        self.line('[main/INFO] (FabricLoader) Loading Minecraft 1.20.4 with Fabric Loader 0.16.9')

    def raw(self, text):
        with self.path.open('ab') as f:
            f.write(text.encode())

    def line(self, text):
        self.raw(f'[13:28:07] {text}\n')

    def chat(self, text):
        self.line('[Render thread/INFO] (Minecraft) [System] [CHAT] ' + text.replace('\n', '\\n'))


class World:
    """The game's state, and commands that change it."""

    def __init__(self, log):
        self.log = log
        self.screen = 'TitleScreen'
        self.opened = None  # when the world was opened
        self.stands_at = None  # the tick at which the time stands still
        self.multiplayer = {'multiplayer': True, 'multiplayer_unknown': None}.get(mode, False)
        self.frozen = False
        self.play_ended = threading.Event()
        self.snapshot = 0
        self.shown = {}  # snapshot -> (screen, its widgets and slots)
        args = sys.argv if agent else json.loads(os.environ.get('CAKE_MINECRAFT_MCP_RUN', '{}')).get('args', [])
        self.quick_play = args[args.index('--quickPlaySingleplayer') + 1] if '--quickPlaySingleplayer' in args else None
        if mode in ('world', 'world_stuck', 'multiplayer', 'multiplayer_unknown'):
            self.open()

    def open(self):
        self.opened, self.screen, self.stands_at = time.time(), None, None

    @property
    def tick(self):
        if self.opened is None:
            return None
        return self.stands_at if self.stands_at is not None else int((time.time() - self.opened) * 20)

    def status(self):
        age = time.time() - started
        state = 'starting' if age < 0.4 else 'in_world' if self.opened else 'title' if self.screen == 'TitleScreen' else 'menu'
        if self.quick_play and not self.opened and age >= 0.4:
            if not (RUN / 'saves' / self.quick_play / 'level.dat').is_file() or mode == 'world_ignored':
                pass  # like the game: it stays at the title screen
            elif mode == 'world_asks':
                self.screen, state = 'BackupConfirmScreen', 'menu'
            elif mode == 'world_slow' and age < 1:
                pass
            elif age < {'world_slow': 3, 'world_loads_long': 60}.get(mode, 1):
                self.screen, state = 'LevelLoadingScreen', 'loading_world'
            else:
                self.open()
                state = 'in_world'
        return {'state': state, 'screen': self.screen, 'singleplayer': bool(self.opened) and self.multiplayer is False,
                'multiplayer': self.multiplayer, 'tick': self.tick, 'not_available': []}

    def show(self):
        self.snapshot += 1
        widgets = [{'id': f'{self.snapshot}.{n}', 'type': 'Button', 'text': text, 'x': x, 'y': y, 'width': 200, 'height': 20,
                    'active': text != 'Realms'} for n, (text, x, y, _) in enumerate(BUTTONS.get(self.screen, []))]
        slots = [{'id': f'{self.snapshot}.s0', 'index': 0, 'x': 8, 'y': 84, 'item': 'minecraft:diamond', 'name': '钻石', 'count': 3},
                 {'id': f'{self.snapshot}.s1', 'index': 1, 'x': 26, 'y': 84}] if self.screen == 'InventoryScreen' else []
        self.shown[self.snapshot] = self.screen, widgets + slots
        return {'screen': self.screen, 'class': self.screen and f'net.minecraft.{self.screen}', 'title': self.screen or '',
                'width': 427, 'height': 240, 'widgets': widgets, 'slots': slots, 'more': 0}

    def click(self, args):
        with (folder / 'clicks').open('a') as f:
            f.write(json.dumps(args) + '\n')
        before, found = self.status(), None
        if 'target' in args:
            screen, things = self.shown.get(int(args['target'].split('.')[0]), (None, []))
            found = next((t for t in things if t['id'] == args['target']), None)
            if screen != self.screen or not found:
                raise Refused('SCREEN_CHANGED', 'The screen has changed. Look at it again.')
        elif 'text' in args:
            fitting = [w for w in self.show()['widgets'] if w['text'].lower() == args['text'].lower()]
            if not fitting:
                raise Refused('NO_SUCH_WIDGET', 'Texts here: ' + ', '.join(b[0] for b in BUTTONS.get(self.screen, [])))
            if len(fitting) > 1:
                raise Refused('SEVERAL_WIDGETS', 'Their ids: ' + ', '.join(w['id'] for w in fitting))
            found = fitting[0]
        if found and not found.get('active', True):
            raise Refused('WIDGET_INACTIVE', 'It is switched off.')
        scale = 1 if args.get('unit') == 'gui' else 2
        x, y = (found['x'] + 1, found['y'] + 1) if found else (args['x'] / scale, args['y'] / scale)
        if mode != 'dead_mouse':
            for _, left, top, opens in BUTTONS.get(self.screen, []):
                if left <= x < left + 200 and top <= y < top + 20 and opens:
                    self.screen = opens if opens != 'back' else None if self.opened else 'TitleScreen'
                    self.stands_at = None
                    break
        if mode == 'jumpy':
            self.screen = 'OptionsScreen'
        if mode == 'crosstalk' and self.screen == 'OptionsScreen':
            (folder.parent / 'clicked').touch()
        result = {'before': before, 'after': self.status()}
        if found:
            result['clicked'] = {'id': found['id'], 'type': found.get('type', 'Slot'), 'text': found.get('text', ''), 'x': x, 'y': y}
        if mode == 'crash' and self.screen == 'OptionsScreen':
            threading.Timer(0.1, os._exit, [1]).start()
        return result

    def type(self, args):
        with (folder / 'clicks').open('a') as f:
            f.write(json.dumps(args) + '\n')
        focused = {'type': 'EditBox', 'text': 'Name', 'value': args['text']} if 'text' in args else None
        return {'before': self.status(), 'after': self.status(), 'focused': focused}

    def scroll(self, args):
        with (folder / 'clicks').open('a') as f:
            f.write(json.dumps(args) + '\n')
        return {'before': self.status(), 'after': self.status()} | ({'at': {'text': args['text']}} if 'text' in args else {})

    def use(self, args):
        with (folder / 'clicks').open('a') as f:
            f.write(json.dumps(args) + '\n')
        if args.get('block') == [9, 9, 9]:
            raise Refused('NOT_IN_SIGHT', 'Nothing within reach.')
        before = self.status()
        if self.opened is None:
            raise Refused('NOT_IN_WORLD', 'Keys need a world.')
        self.log.chat('The chest creaks')
        if args.get('block'):  # the server answers a moment later
            threading.Timer(0.2, setattr, (self, 'screen', 'ContainerScreen')).start()
        return {'looking_at': {'type': 'nothing'}, 'before': before, 'after': self.status(), 'press_read': True, 'held_ticks': args['hold_ticks']}

    def call(self, args):
        with (folder / 'clicks').open('a') as f:
            f.write(json.dumps(args) + '\n')
        if not session['allowed_calls']:
            raise Refused('CALLS_NOT_ALLOWED', 'The list is empty.')
        self.log.chat('The machine hums')
        return {'value': 5, 'type': 'java.lang.Integer'}

    def play(self, args):
        with (folder / 'clicks').open('a') as f:
            f.write(json.dumps(args) + '\n')
        self.play_ended.clear()
        last = args.get('start_time', 0) + args['steps'][-1].get('at', 0) - time.time()
        if 0 < last <= 90:
            self.play_ended.wait(last)
        return {'played': len(args['steps']), 'keys': 0, 'clicks': 0, 'seconds': 0.1, 'failed': {}, 'after': self.status()}

    def end_play(self):
        self.play_ended.set()
        (folder / 'play_ended').touch()
        return {}

    def open_screen(self, args):
        before = self.status()
        if 'key' in args:
            if args['key'] not in KEYS:
                raise Refused('NO_SUCH_KEY', 'Similar: ' + ', '.join(KEYS))
            if self.screen:
                raise Refused('SCREEN_OPEN', 'Close it first.')
            if not KEYS[args['key']]:
                raise Refused('NO_SCREEN_OPENED', 'No other screen showed within 2 s.')
            self.screen = KEYS[args['key']]
        elif 'class' in args:
            if args['class'] != 'mymod.MyScreen':
                raise Refused('UNSUPPORTED_SCREEN', 'It has no public constructor the bridge can use.')
            self.screen = 'MyScreen'
        elif args == {'close': True}:
            self.screen = None if self.opened else 'TitleScreen'
        return {'before': before, 'after': self.status()}

    def command(self, args):
        if self.opened is None:
            raise Refused('NOT_IN_WORLD', 'Open a world first.')
        name, _, rest = args['command'].removeprefix('/').partition(' ')
        if name == 'say':
            self.log.chat(f'[Dev] {rest}')
        elif name == 'time':
            self.log.chat('Set the time to 1000')
        elif name == 'flood':
            for n in range(int(rest)):
                self.log.chat(f'line {n}')
        elif name == 'later':  # later <seconds> <text>
            threading.Timer(float(rest.split()[0]), self.log.chat, [rest.split(' ', 1)[1]]).start()
        elif name == 'error_later':
            line = '[13:28:07] [Render thread/ERROR] (mymod) no renderer'
            threading.Timer(float(rest), lambda: print(line, flush=True)).start()
        elif name == 'log':
            self.log.line(rest)
            print(rest, flush=True)
        elif name == 'half':
            self.log.raw(rest)
        elif name == 'pause':
            self.stands_at, self.screen = self.tick, 'PauseScreen'
        elif name == 'leave':
            self.opened, self.screen, self.quick_play = None, 'TitleScreen', None
        elif name == 'join':
            self.multiplayer = True
        elif name == 'freeze':  # for some seconds
            self.frozen = time.time() + float(rest)
        elif name == 'crash':
            threading.Timer(0.5, lambda: (crash(), os._exit(255))).start()
        else:
            self.log.chat('Unknown or incomplete command, see below for error')
        return {}


log = Log()
world = World(log)


def odd_status() -> dict:
    """What `mode` makes of the status."""
    result, age = world.status(), time.time() - started
    if mode == 'crash_ready':
        if age > 0.3:
            crash()
            os._exit(255)
        result['state'] = 'starting'
    if mode == 'noisy' and age > 1.5 and not (folder / 'noise').exists():
        (folder / 'noise').touch()
        print('[12:00:00] [Render thread/ERROR] (stand-in) no texture', flush=True)
    if mode == 'partly':
        result['not_available'] = [{'operation': 'screenshot', 'why': 'No name for it.'}]
    if mode.startswith('unknown') and (mode != 'unknown_then_title' or age < 1.5):
        result |= {'state': 'unknown', 'screen': None, 'singleplayer': None}
    if mode == 'singleplayer_unknown':
        result['singleplayer'] = None
    if mode in ('no_stop', 'unknown_no_stop'):
        result['not_available'] = [{'operation': 'stop', 'why': 'client.stop is missing.'}]
    if mode == 'status_fails' and age > 1:
        raise Refused('INTERNAL', 'A mod broke the screen.')
    if mode == 'hung' and age > 2:
        raise Refused('GAME_NOT_RESPONDING', 'It may be frozen.')
    return result


def screenshot(args) -> dict:
    shown = world.screen == 'OptionsScreen' and mode != 'same_picture'
    width = {'wrong_size': 5, 'big_picture': 2000}.get(mode, 4)
    result = picture(int(shown), 200 if shown else 100, width)
    if width > args.get('max_size', width):
        result['small'] = picture(int(shown) + 2, 50, args['max_size'])['path']
    return result


def stop() -> dict:
    global first_stop
    if mode == 'hung':
        raise Refused('GAME_NOT_RESPONDING', 'It may be frozen.')
    if mode == 'busy_then_saves' and time.time() - (first_stop := first_stop or time.time()) < 1.5:
        raise Refused('GAME_NOT_RESPONDING', 'It is loading.')
    if mode not in ('frozen', 'world_stuck'):
        (folder / 'asked_to_stop').touch()
        if mode in ('no_stop', 'no_stop_unannounced', 'unknown_no_stop'):
            raise Refused('NOT_ON_THIS_VERSION', 'client.stop is missing.')
        if mode == 'crash_on_stop':
            crash()
        threading.Timer(2 if mode in SAVES else 0.1, done.set).start()
    return {}


def mods() -> dict:
    if mode == 'partly':
        raise Refused('NOT_ON_THIS_VERSION', 'The bridge can only ask Fabric.')
    return {'count': 2, 'mods': ['minecraft 1.20.4', 'fakemod 1.0']}


def open_world() -> dict:
    if mode == 'partly':
        raise Refused('NOT_ON_THIS_VERSION', 'client.open_world is missing.')
    with (folder / 'open_world').open('a') as f:
        f.write('x')
    world.quick_play = 'cake-minecraft-mcp'
    return {}


def operate(op: str, args: dict) -> dict:
    if world.frozen > time.time():
        raise Refused('GAME_NOT_RESPONDING', 'It may be frozen.')
    if op not in ('status', 'stop') and world.multiplayer is not False:
        raise Refused('MULTIPLAYER_REFUSED', 'This is a server.')
    if mode == 'crosstalk' and (folder.parent / 'clicked').exists():
        world.screen = 'OptionsScreen'
    if op == 'click_refused':
        raise Refused('CLICK_REFUSED', 'The library refused it.')
    if op == 'refuse':
        raise Refused('NOT_IN_WORLD', 'Open a world first.')
    return {'status': odd_status, 'stop': stop, 'mods': mods, 'open_world': open_world, 'screen': world.show, 'window': lambda: {'width': 4, 'height': 2},
            'screenshot': lambda: screenshot(args), 'click': lambda: world.click(args), 'type': lambda: world.type(args),
            'scroll': lambda: world.scroll(args), 'command': lambda: world.command(args),
            'use': lambda: world.use(args), 'play': lambda: world.play(args), 'end_play': world.end_play, 'call': lambda: world.call(args),
            'open_screen': lambda: world.open_screen(args)}[op]()


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        ok = self.headers['Authorization'] == 'Bearer ' + session['token']
        op = self.path.removeprefix('/v1/')
        args = json.loads(self.rfile.read(int(self.headers.get('Content-Length', 0))) or '{}')
        if op in ('crash', 'crash_silently', 'close'):  # in the middle of a call
            if op != 'close':
                crash(op == 'crash')
            threading.Timer(0.5, os._exit, [0 if op == 'close' else 255]).start()
            self.connection.close()
            return
        try:
            reply = {'protocol': 1, 'ok': False} if op == 'garbage' else {'protocol': 1, 'ok': True, 'result': operate(op, args)}
        except Refused as e:
            reply = {'protocol': 1, 'ok': False, 'error': dict(zip(('code', 'message'), e.args))}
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
if not agent:  # what the init script does after the game
    run_dir = str(Path('run').resolve())  # Fabric's plugin tells the agent's argument twice
    record = Path(os.environ['CAKE_MINECRAFT_MCP_RECORD'])
    record.parent.mkdir(exist_ok=True)
    record.write_text(json.dumps({
        'folder': run_dir, 'java': sys.executable,
        'java_args': [__file__, '-Dlog=' + run_dir + '\\log.xml'], 'class_path': __file__, 'main': 'fake.Main',
        'main_args': ['--own'], 'environment': {'MOD_CLASSES': 'main'}, 'about': os.environ['CAKE_MINECRAFT_MCP_ABOUT']}), encoding='utf-8')

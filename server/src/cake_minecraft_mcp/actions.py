"""What the tools do in a running game. Every function may block, and raises BridgeError."""
import threading
import time
from contextlib import nullcontext
from pathlib import Path

from .client import BridgeError
from .game import GameHandle
from .latestlog import chat_text, shortened
from .matcher import Matcher

MOST_LINES = 50
LAST_LINES = 10  # with a wait that found nothing
POLL_S = 0.05
STILL_S = 3  # a world whose time stands still for so long is paused
SLOW_TICK_S = 0.2  # four times as long as normal
BUTTONS = {'left': 0, 'right': 1, 'middle': 2}
ONE_PLACE = 'Give exactly one of `target`, `text`, and `x` with `y`.'


def ask_singleplayer(game: GameHandle) -> dict:
    """The status, unless the game is on a server: other people's chat and rules are none of our business."""
    status = game.ask_status()
    if (multiplayer := status.get('multiplayer')) is not False:
        why = 'The game is on a multiplayer server' if multiplayer else "The bridge can't tell whether the game is on a server"
        raise BridgeError('MULTIPLAYER_REFUSED', f'{why}, so only mc_status and mc_stop work.')
    return status


def command(game: GameHandle, command: str, ticks: int, cancel: threading.Event) -> dict:
    position = game.action_position = game.log.end()  # says so now, not after the command, if there is no log
    game.call('command', command=command)
    try:
        return _let_time_pass(game, ticks, cancel) | _chat_from(game, position) | {'log_position': position}
    except BridgeError as e:
        raise BridgeError(e.code, f'The command was sent. After that: {e.message}', **e.details) from None


def _let_time_pass(game: GameHandle, ticks: int, cancel: threading.Event) -> dict:
    first = last = tick = ask_singleplayer(game).get('tick')
    begin = moved = time.monotonic()
    why = None
    while tick is not None and tick - first < ticks and not why:
        _pause(cancel)
        status, now = ask_singleplayer(game), time.monotonic()
        tick = status.get('tick')
        if tick is not None and tick != last:
            last, moved = tick, now
        elif now - moved > STILL_S:
            why = (f"The world's time has stood still for {STILL_S} s, so nothing may have come of it yet. The game may be "
                   f'paused. Its screen: {status.get("screen")}.')
        elif now - begin > 10 + ticks * SLOW_TICK_S:
            why = 'The game runs very slowly.'
    if tick is None:
        why = 'There is no world open any more.'
    return {'ticks_waited': (last or 0) - (first or 0)} | ({'why': why} if why else {})


def read_chat(game: GameHandle, position: int | None) -> dict:
    ask_singleplayer(game)
    with game.reading_chat:
        result = _chat_from(game, game.chat_position if position is None else position)
        game.chat_position = result['position']
    return result


def _chat_from(game: GameHandle, position: int) -> dict:
    lines, more = [], False
    for after, line in game.log.lines(position):
        if (text := chat_text(line)) is not None:
            if more := len(lines) == MOST_LINES:
                break
            lines.append(text)
        position = after
    result = {'chat': [shortened(line) for line in lines], 'position': position}
    if more:
        result |= {'more': True, 'hint': f'There is more. Continue with mc_read_chat and position {position}.'}
    if result['chat'] != lines:
        result['log_file'] = str(game.log.path)
    return result


def wait_log(game: GameHandle, text: str | None, regex: str | None, limit_s: float, position: int | None,
             cancel: threading.Event) -> dict:
    if bool(text) == bool(regex):
        raise BridgeError('BAD_REQUEST', 'Give either `text` or `regex`, and not an empty one.')
    end = time.monotonic() + limit_s
    position = game.action_position if position is None else position
    try:
        ask_singleplayer(game)
    except BridgeError as e:
        if e.code != 'GAME_NOT_RESPONDING':  # a busy game may be just what somebody waits for
            raise
    with Matcher(regex) if regex else nullcontext() as matcher:
        if matcher:
            matcher.first([])  # a wrong expression is an error now, not after a long wait
        while True:
            last_time = time.monotonic() >= end
            game.check_running()
            found, position = _find(game, text, matcher, position, may_be_missing=not last_time)
            if found is not None:
                _until_it_answers(game, end, cancel)
                return {'line': shortened(found), 'position': position} | (
                    {'log_file': str(game.log.path)} if shortened(found) != found else {})
            if last_time:
                break
            _pause(cancel)
    _until_it_answers(game, end, cancel)
    last = [shortened(line) for line in game.log.last(LAST_LINES)]
    raise BridgeError('NO_MATCH', f'No line matched within {limit_s:g} s. Last lines of the log:\n' + '\n'.join(last),
                      last_lines=last, position=position)


def _find(game: GameHandle, text: str | None, matcher: Matcher | None, position: int,
          may_be_missing: bool) -> tuple[str | None, int]:
    """The first line that matches and the position after it, or None and the position after the last whole line."""
    try:
        if not matcher:
            for position, line in game.log.lines(position):
                if text in line:
                    return line, position
        elif new := list(game.log.lines(position)):
            found = matcher.first([line for _, line in new])
            position, line = new[-1 if found is None else found]
            return None if found is None else line, position
    except BridgeError as e:
        if e.code != 'NO_LOG' or not may_be_missing:
            raise
    return None, position


def _until_it_answers(game: GameHandle, end: float, cancel: threading.Event) -> None:
    """Nothing from the log is shown before it's clear that the game is still in singleplayer."""
    while True:
        try:
            ask_singleplayer(game)
            return
        except BridgeError as e:
            if e.code != 'GAME_NOT_RESPONDING' or time.monotonic() >= end:
                raise
        _pause(cancel)


def _pause(cancel: threading.Event) -> None:
    if cancel.wait(POLL_S):
        raise BridgeError('CANCELLED', 'The call was cancelled.')


def screen(game: GameHandle) -> dict:
    return game.call('screen')


def open_screen(game: GameHandle, key: str | None, screen_class: str | None, close: bool) -> dict:
    given = {'key': key, 'class': screen_class, 'close': close or None}
    given = {name: value for name, value in given.items() if value is not None}
    if len(given) != 1:
        raise BridgeError('BAD_REQUEST', 'Give exactly one of `key`, `screen_class` and `close`.')
    return _act(game, 'open_screen', given)


def click(game: GameHandle, target: str | None, text: str | None, x: float | None, y: float | None, button: str,
          shift: bool, ctrl: bool) -> dict:
    place = _place(target, text, x, y)
    if not place:
        raise BridgeError('BAD_REQUEST', ONE_PLACE)
    return _act(game, 'click', place | {'button': BUTTONS[button], 'shift': shift, 'ctrl': ctrl})


def scroll(game: GameHandle, direction: str, notches: int, target: str | None, text: str | None, x: float | None, y: float | None) -> dict:
    return _act(game, 'scroll', _place(target, text, x, y) | {'amount': notches if direction == 'up' else -notches})


def _place(target: str | None, text: str | None, x: float | None, y: float | None) -> dict:
    """Empty if none is given."""
    given = {name: value for name, value in {'target': target, 'text': text, 'x': x, 'y': y}.items() if value is not None}
    if set(given) not in (set(), {'target'}, {'text'}, {'x', 'y'}):
        raise BridgeError('BAD_REQUEST', ONE_PLACE)
    return given | ({'unit': 'gui'} if 'x' in given else {})


def type_in(game: GameHandle, text: str | None, key: str | None, shift: bool, ctrl: bool) -> dict:
    if (text is None) == (key is None):
        raise BridgeError('BAD_REQUEST', 'Give exactly one of `text` and `key`.')
    return _act(game, 'type', ({'key': key} if text is None else {'text': text}) | {'shift': shift, 'ctrl': ctrl})


def use(game: GameHandle, key: str, block: list[int] | None, side: str | None, sneak: bool, hold_ticks: int, ticks: int,
        cancel: threading.Event) -> dict:
    position = game.log.end()
    result = _act(game, 'use', {'key': key, 'block': block, 'side': side, 'sneak': sneak, 'hold_ticks': hold_ticks})
    try:
        passed = _let_time_pass(game, ticks, cancel)
        after = {name: value for name, value in ask_singleplayer(game).items() if name in result['after']}  # the server may answer late
        return result | {'after': after} | passed | _chat_from(game, position) | {'log_position': position}
    except BridgeError as e:
        raise BridgeError(e.code, f'The key was pressed. After that: {e.message}', **e.details) from None


def play(game: GameHandle, steps: list[dict], start_time: float | None, cancel: threading.Event) -> dict:
    def click(one: dict) -> dict:
        place = {name: one[name] for name in ('target', 'x', 'y') if one.get(name) is not None}
        return place | {'button': BUTTONS[one['button']], 'shift': one['shift']}

    given = [{name: [click(one) for one in value] if name == 'clicks' else value for name, value in step.items() if value or name == 'at' and value is not None} for step in steps]
    played = threading.Event()

    def end_early() -> None:
        while not played.wait(POLL_S):
            if cancel.is_set():
                try:
                    game.call('end_play')  # again and again: the first one may come before the game has begun
                except BridgeError:
                    pass  # then there is nothing left to end, or it ends at its own limit
                played.wait(5 * POLL_S)

    watch = threading.Thread(target=end_early, daemon=True)
    watch.start()
    try:
        return _act(game, 'play', {'steps': given} | ({} if start_time is None else {'start_time': start_time}))
    finally:
        played.set()
        watch.join()  # so it can't end the next one


def call(game: GameHandle, method: str | None, field: str | None, class_name: str | None, args: list, static_field: str | None,
         block_entity: list[int] | None, thread: str) -> dict:
    if (method is None) == (field is None):
        raise BridgeError('BAD_REQUEST', 'Give exactly one of `method` and `field`.')
    if field is not None and args:
        raise BridgeError('BAD_REQUEST', 'A field takes no `args`. It is only read.')
    if static_field is not None and block_entity is not None:
        raise BridgeError('BAD_REQUEST', 'Give `static_field` or `block_entity`, not both.')
    if class_name is None and block_entity is None:
        raise BridgeError('BAD_REQUEST', 'Give `class_name`. Only with `block_entity` it can be left out.')
    on = {'field': static_field} if static_field is not None else {'block_entity': block_entity} if block_entity is not None else None
    given = {'class': class_name, 'method': method, 'field': field, 'args': args or None, 'on': on, 'thread': thread}
    return _act(game, 'call', {name: value for name, value in given.items() if value is not None})


def _act(game: GameHandle, operation: str, args: dict) -> dict:
    try:
        game.action_position = game.log.end()
    except BridgeError:
        game.action_position = 0  # only waiting for a log line needs the log
    result = game.call(operation, **args)
    for when in ('before', 'after'):
        result.get(when, {}).pop('not_available', None)
    return result | {'log_position': game.action_position}


def screenshot(game: GameHandle, max_size: int) -> dict:
    """`picture` is the content of the PNG file."""
    result = game.call('screenshot', max_size=max_size)
    try:
        picture = Path(result.pop('small', result['path'])).read_bytes()
    except OSError as e:
        raise BridgeError('SCREENSHOT_FAILED', f'The picture can\'t be read ({type(e).__name__}): {result["path"]}') from None
    return result | {'picture': picture}

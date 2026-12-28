"""The private folder one game shares with the server."""
import json
import secrets
from pathlib import Path

from .client import PROTOCOL
from .profile import Profile


def create_session(home: Path, profile: Profile) -> tuple[str, Path, str]:
    """Returns the game's id, its folder and its token."""
    sessions = home / 'sessions'
    sessions.mkdir(parents=True, exist_ok=True)
    n = 1
    while True:
        game_id = f'{profile.name}-{n}'
        try:
            (sessions / game_id).mkdir()
            break
        except FileExistsError:
            n += 1
    folder = sessions / game_id
    token = secrets.token_hex(32)
    (folder / 'session.json').write_text(json.dumps({
        'protocol': PROTOCOL, 'game_id': game_id, 'token': token,
        'mc_version': profile.mc_version, 'names': profile.names,
        'options': {'quiet_start': profile.quiet_start, 'ignore_input': profile.ignore_input}}), encoding='utf-8')
    return game_id, folder, token


def read_answer(folder: Path, name: str) -> dict | None:
    """What the agent wrote, or None before that: game.json once it found the game, error.json if it can't work."""
    try:
        return json.loads((folder / name).read_text(encoding='utf-8'))
    except (OSError, ValueError):  # also while a virus scanner holds it; whoever waits asks again
        return None

"""Talks to the agent inside the game."""
import http.client
import json

PROTOCOL = 1


class BridgeError(Exception):
    """An error the caller can act on: a fixed code and a sentence that says what to do."""

    def __init__(self, code: str, message: str, **details):
        super().__init__(f'{code}: {message}')
        self.code = code
        self.message = message
        self.details = details  # facts a program may want without reading the sentence


class ConnectionLost(BridgeError):
    """The agent's web server is gone, not only slow. Usually the game is ending."""


def call(port: int, token: str, operation: str, args: dict, timeout_s: float = 30) -> dict:
    # A direct connection to this PC: proxy settings must never see the token
    connection = http.client.HTTPConnection('127.0.0.1', port, timeout=timeout_s)
    try:
        connection.request('POST', f'/v1/{operation}', json.dumps(args).encode(),
                           {'Authorization': f'Bearer {token}', 'Content-Type': 'application/json'})
        reply = json.loads(connection.getresponse().read())
    except (OSError, http.client.HTTPException) as e:
        kind = BridgeError if isinstance(e, TimeoutError) else ConnectionLost
        raise kind('GAME_NOT_RESPONDING', f'No answer from the game ({type(e).__name__}).') from None
    except ValueError:
        raise BridgeError('BAD_REPLY', "The game's answer isn't valid JSON.") from None
    finally:
        connection.close()
    if not isinstance(reply, dict) or reply.get('protocol') != PROTOCOL:
        raise BridgeError('WRONG_PROTOCOL', 'Agent and server are from different releases. Update both.')
    try:
        if reply['ok']:
            return reply['result']
        error = BridgeError(reply['error']['code'], reply['error']['message'])
    except (KeyError, TypeError):
        raise BridgeError('BAD_REPLY', "The game's answer has no result.") from None
    raise error

"""Runs as a program for matcher.py. The first line of input is the pattern, each other one a list of lines to look at.

The argument is the limit in seconds for reading the pattern, and again for each list. It holds here as well, because the server may be gone by then.
"""
import faulthandler
import json
import os
import re
import sys

nowhere = open(os.devnull, 'w')


def limit() -> None:
    """Ends the process if `cancel` isn't called in time, even in a search that never lets go."""
    faulthandler.dump_traceback_later(float(sys.argv[1]), exit=True, file=nowhere)


cancel = faulthandler.cancel_dump_traceback_later
try:
    text = json.loads(sys.stdin.buffer.readline())
    limit()
    pattern = re.compile(text)
    cancel()
    print('{"found": null}', flush=True)
except re.error as e:
    print(json.dumps({'error': str(e)}), flush=True)
    sys.exit()
for question in sys.stdin.buffer:
    lines = json.loads(question)
    limit()
    print(json.dumps({'found': next((n for n, line in enumerate(lines) if pattern.search(line)), None)}), flush=True)
    cancel()

"""Runs as a program for matcher.py. The first line of input is the pattern, each other one a list of lines to look at.

The argument is the limit in seconds for each list. It holds here as well, because the server may be gone by then.
"""
import faulthandler
import json
import os
import re
import sys

try:
    pattern = re.compile(json.loads(sys.stdin.buffer.readline()))
    print('{"found": null}', flush=True)
except re.error as e:
    print(json.dumps({'error': str(e)}), flush=True)
    sys.exit()
nowhere = open(os.devnull, 'w')
for question in sys.stdin.buffer:
    lines = json.loads(question)
    faulthandler.dump_traceback_later(float(sys.argv[1]), exit=True, file=nowhere)  # ends even a search that never lets go
    print(json.dumps({'found': next((n for n, line in enumerate(lines) if pattern.search(line)), None)}), flush=True)
    faulthandler.cancel_dump_traceback_later()

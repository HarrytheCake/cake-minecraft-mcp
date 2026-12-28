"""Runs as a program for matcher.py. The first line of input is the pattern, each other one a list of lines to look at."""
import json
import re
import sys

try:
    pattern = re.compile(json.loads(sys.stdin.buffer.readline()))
    print('{"found": null}', flush=True)
except re.error as e:
    print(json.dumps({'error': str(e)}), flush=True)
    sys.exit()
for question in sys.stdin.buffer:
    lines = json.loads(question)
    print(json.dumps({'found': next((n for n, line in enumerate(lines) if pattern.search(line)), None)}), flush=True)

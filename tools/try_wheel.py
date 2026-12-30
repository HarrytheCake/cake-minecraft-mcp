"""Starts the server from a wheel as a user would, without this repo, and asks for its tools.

    python tools/try_wheel.py dist/cake_minecraft_mcp-0.1.0-py3-none-any.whl
"""
import json
import subprocess
import sys
import tempfile
from pathlib import Path

REQUESTS = [{'jsonrpc': '2.0', 'id': 1, 'method': 'initialize', 'params': {'protocolVersion': '2025-06-18', 'capabilities': {}, 'clientInfo': {'name': 'try', 'version': '1'}}},
            {'jsonrpc': '2.0', 'method': 'notifications/initialized'},
            {'jsonrpc': '2.0', 'id': 2, 'method': 'tools/list'}]


def main(wheel: str) -> int:
    wheel = str(Path(wheel).resolve())
    with tempfile.TemporaryDirectory() as folder:  # not in the repo, so nothing of it is found by accident
        found = subprocess.run(['uv', 'run', '--no-project', '--isolated', '--with', wheel, 'python', '-c',
                                'from cake_minecraft_mcp.mcp_server import AGENT; print(AGENT.is_file(), AGENT.parent.name)'],
                               cwd=folder, capture_output=True, text=True, timeout=300)
        if found.stdout.split() != ['True', 'cake_minecraft_mcp']:
            print('The agent jar was not found in the package:', found.stdout, found.stderr)
            return 1
        server = subprocess.Popen(['uvx', '--from', wheel, 'cake-minecraft-mcp', '--home', folder], cwd=folder, text=True, encoding='utf-8',
                                  stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        try:
            tools = version = None
            for request in REQUESTS:
                server.stdin.write(json.dumps(request) + '\n')
                server.stdin.flush()
                while 'id' in request:
                    line = server.stdout.readline()
                    if not line:
                        print('The server ended')
                        return 1
                    answer = json.loads(line)
                    if answer.get('id') == request['id']:
                        tools = answer['result'].get('tools')
                        version = version or answer['result'].get('serverInfo', {}).get('version')
                        break
        finally:
            server.stdin.close()  # the server ends when its client is gone
            server.wait(30)
    if version != Path(wheel).name.split('-')[1]:
        print('The server names another version than its package:', version)
        return 1
    print(f'{version}: {len(tools)} tools, and the agent jar is in the package')
    return 0 if any(tool['name'] == 'mc_start' for tool in tools) else 1


if __name__ == '__main__':
    sys.exit(main(sys.argv[1]))

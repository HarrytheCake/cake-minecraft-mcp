"""The real server, but with its own slots, short time limits and no look at this PC's free memory."""
import functools
import sys
from pathlib import Path

import cake_minecraft_mcp.launcher
import cake_minecraft_mcp.slots
from cake_minecraft_mcp import mcp_server

root = Path(sys.argv[1])
cake_minecraft_mcp.launcher.free_memory = lambda: 32 << 30
cake_minecraft_mcp.slots.default_bases = lambda: (root / 'cake', root / 'skill')
mcp_server.Launcher = functools.partial(mcp_server.Launcher, stop_limit_s=1, save_limit_s=5)
sys.exit(mcp_server.main(['--home', str(root / 'home'), '--agent', str(root / 'agent.jar'), *sys.argv[2:]]))

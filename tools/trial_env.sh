# For show.sh, ring.sh and run9.sh: sets ROOT, PYTHON and PYTHONPATH. PYTHON may be set before, to use another environment.
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -W)" || exit 1 # pwd -W: a Windows path, so this needs Git Bash
PYTHON="${PYTHON:-$ROOT/server/.venv/Scripts/python.exe}"
if ! command -v "$PYTHON" >/dev/null; then
	echo "There is no Python at $PYTHON. Run 'uv sync --project server' in the repo, or set PYTHON to one with the server's dependencies." >&2
	exit 1
fi
export PYTHONPATH="$ROOT/server/src;$ROOT/tools"

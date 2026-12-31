#!/usr/bin/env bash
# THROWAWAY TRIAL, see docs/trials/many-game-show.md
# run9.sh old|lamps|cushions <folder with the scenes> [scene ...]
: "${2:?usage: run9.sh old|lamps|cushions <folder with the scenes> [scene ...]}"
source "$(dirname "${BASH_SOURCE[0]}")/tools/trial_env.sh"
timeout 110 "$PYTHON" "$ROOT/tools/trial_nine.py" "$@" 2>&1 | tail -8 | cut -c1-420

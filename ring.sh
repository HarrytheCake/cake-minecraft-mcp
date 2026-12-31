#!/usr/bin/env bash
# THROWAWAY TRIAL, see docs/trials/many-game-show.md
# SCORE=<score.json> OUT=<folder for the results> ring.sh <first bar> <bars> [number of games]
: "${SCORE:?set it to the score.json of your song}" "${OUT:?set it to a folder for the results}" "${2:?usage: ring.sh <first bar> <bars> [number of games]}"
source "$(dirname "${BASH_SOURCE[0]}")/tools/trial_env.sh"
export CAKE_TICKS_A_SECOND="${CAKE_TICKS_A_SECOND:-18.4}"
"$PYTHON" "$ROOT/tools/trial_ring.py" "$SCORE" "$OUT" "$@" 2>&1 | cut -c1-600

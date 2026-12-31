#!/usr/bin/env bash
# THROWAWAY TRIAL, see docs/trials/many-game-show.md
# SCORE=<score.json> SCENES=<folder with the scenes> show.sh <first bar> <bars> [games, such as 2,3,20-25]
: "${SCORE:?set it to the score.json of your song}" "${SCENES:?set it to the folder with the scenes}" "${2:?usage: show.sh <first bar> <bars> [games]}"
source "$(dirname "${BASH_SOURCE[0]}")/tools/trial_env.sh"
export CAKE_TICKS_A_SECOND="${CAKE_TICKS_A_SECOND:-18.4}"
"$PYTHON" "$ROOT/tools/trial_show.py" "$SCORE" "$SCENES" "$@" 2>&1

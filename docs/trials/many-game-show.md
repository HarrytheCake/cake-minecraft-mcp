# Trial: 25 games play a video and its music

**This is trial code. It isn't a feature, isn't supported and isn't meant to be merged as it is.** It is here so that the code is safe and can be read. It continues [the show](../results/show.md).

25 small dev clients fill a screen of 1920×1080 in a 5×5 grid. The outer sixteen play a song with note blocks, doors, pistons and rockets. The inner nine show the same video, each in its own way. All of them tick at the same moments, 18.4 times a second, because that fits the tempo of the song it was made for.

**No video, music, score or other media is in this repo.** You bring your own, and need the right to use it.

## The parts

| Where | What |
|---|---|
| `agent/…/input/FastBuilder.java` | 1.12.2: the player builds one picture after the other out of blocks, many blocks in a tick |
| `agent/…/input/MapScreen.java` | 1.12.2: a video on maps in item frames |
| `agent/…/input/Tempo.java` | 1.12.2: another number of ticks a second, at the same moments in every game |
| `trial-container/` | Forge 1.12.2 mod: a container with 576 slots shows the video with items |
| `trial-stage/old/` | Forge 1.12.2 mod: trapdoors, sheep, or a wall for each picture with a teleport between them |
| `trial-stage/new/` | NeoForge 1.21.1 mod: copper bulbs or redstone lamps |
| `trial-cushion/` | Fabric 26.4.1 mod: 576 cushions |
| `tools/trial_*.py` | Start the games, run the scenes and record them |
| `show.sh`, `ring.sh`, `run9.sh` | Short ways to start three of them |

The server got the tool `mc_raw`, up to 32 games instead of 16, copies up to 199 instead of 99, and keeps 1.5 GB of memory free instead of 2.5.

## What you bring

- Windows with Git Bash, ffmpeg with `gfxcapture`, and for `show.sh` also `nvidia-smi`. The first monitor is recorded.
- The profiles `forge-1.12.2`, `fabric-26.4.1`, `kubejs-1.21.1` (for `trial_stage.py` and `run9.sh`) and `trial-1.21.1` (for `show.sh`; a 1.21.1 NeoForge profile too). They need what [step 8](../results/step-8.md#try-it) says, with a flat `world`.
- **Video:** a folder with one folder for each scene: `bulbs-night`, `trapdoors`, `builder`, `teleport`, `map`, `cushions-mono`, `sheep-face`, `container` and `lamp-day`. In each lies `32x18.bin`: one byte for each cell, 0 for dark and 1 for light, row by row from the top left, picture after picture. A picture lasts two ticks.
- For `map` also `pictures.bin`: 384×216 bytes for each picture, each the number of a map colour.
- **Song:** `score.json`, with a list of `[sixteenth, note]` for each part, counted from the start of the song: `{"harp": [[0, 12], [4, 14]], "piston": [[0, null]]}`. Notes go from 0 to 24. A sixteenth lasts two ticks. The names of the parts are `PARTS` in `tools/trial_ring.py`.
- If you like, `volume.json` next to it: `{"harp": [[0, 1.0], [64, 1.2]]}` makes a part louder from a sixteenth on.

## Build

The agent: `gradlew :agent:shadowJar`, as always.

The mods have no build script. Each is compiled with `javac` against the classpath of the matching testbed's dev client, and packed into the jar that the scripts look for:

| Jar | JDK | Sources | Also in the jar |
|---|---|---|---|
| `trial-container/massive-trial.jar` | 8 | `trial-container/src` | |
| `trial-stage/stage-trial-old.jar` | 8 | `trial-stage/old` | |
| `trial-stage/stage-trial-new.jar` | 21 | `trial-stage/new` | `trial-stage/new-meta` |
| `trial-cushion/cushion-trial.jar` | 25 | `trial-cushion/src` | `trial-cushion/res` |

For example, with the classpath in an argument file (Git ignores `args*.txt`, `classes*/` and the jars there):

```
javac @trial-stage/args-new.txt -proc:none -encoding UTF-8 -d trial-stage/classes-new trial-stage/new/stagetrial/*.java
jar cf trial-stage/stage-trial-new.jar -C trial-stage/classes-new . -C trial-stage/new-meta .
```

## Run

The windows cover the whole screen and stay in front until the end.

```
SCORE=<score.json> SCENES=<folder> ./show.sh <first bar> <bars> [games, such as 2,3,20-25]
SCORE=<score.json> OUT=<folder> ./ring.sh <first bar> <bars> [number of games]
./run9.sh old|lamps|cushions <folder with the scenes> [scene ...]
```

`show.sh` runs everything, `ring.sh` only the sixteen that play music, and `run9.sh` one game that goes through its scenes. Videos and results go into the folder you name. The scripts use `server/.venv`; set `PYTHON` for another one, and `CAKE_TICKS_A_SECOND` for another speed. The other `tools/trial_*.py` try one part alone and say at the top what they need.

## Limits that the code states

These are remarks and settings in the code. They weren't measured again for this page.

- One recording for each of the 25 windows takes 2 GB more than one of the whole screen, so `trial_show.py` records the screen.
- Heaps: 288 MB for 1.12.2 (384 to 512 MB for three of the scenes), 512 MB for 1.21.1 and 560 MB for 26.4.1. Five games load at once.
- The map pictures of a whole song have 160 MB, so they are read from the file and not kept in the heap.
- The newer games' own waiting for the next tick is only good to 16 ms. The mods wait the rest in a loop that keeps a processor core busy.
- A redstone lamp needs 4 ticks to go off, so the block behind it goes early.
- 26.4.1 makes no window lower than 240 pixels, so its lower edge lies behind the game below it.
- A game that is too slow to log in never gets into its world. It is closed and started again.

## What must change before a merge

- **`mc_raw` must go,** or stay out of what users get. It hands any operation of the agent any arguments with any time limit, also operations that no tool offers, and skips what the tools check in the server. The agent's own checks stay: the token, singleplayer, the bridge's own world, `allowed_calls`. But the new operations don't all have them, see next.
- **`map_memory` changes the open world without asking which world it is.** It doesn't go through `Game.change`, so it could write maps and items into one of the author's own worlds. The others check only as they begin, not for each picture. `map_wall` opens any file whose path it gets.
- **Less memory stays free:** `KEPT_FREE_GB` is 1.5. It was lowered to fit 25 games onto one PC, and it counts for everybody. Four tests in `server/tests/test_direct.py` fail because of it. They are right and were left as they are.
- **Raised limits:** `--max-games` up to 32 and `copy` up to 199, also for everybody. The README and the design still say 16 games and 2.5 GB.
- **Hooks for everybody:** each 1.12.2 game with MCP names gets the hook in `EntityRenderer.getMouseOver`, and every game of any version gets the new operations, also where they can't work.
- **A file switches the game's clock:** `cake-tempo.txt` in the run folder changes the ticks a second. A file that doesn't begin with a number isn't caught as the agent starts.
- `tools/song.py` reads its tick from an environment variable, and takes the parts `kick`, `snare` and `hat`, which `show.py` has no instruments for.
- The new code works only with fixed names of one version, by reflection, and has no tests of its own.
- The mods and the scripts lie in the root of the repo, and nothing builds the mods automatically.

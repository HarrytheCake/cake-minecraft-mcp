# Results of step 8: twelve games at once

2026-12-28, Windows 11, 32 GB memory, 28 threads, graphics card with 8 GB. **Twelve games ran at once, each with a test of its own, and all twelve got the right result.** They were 1.12.2, the version that needs the least memory. Eight games of the five supported versions passed as well. More games of newer versions didn't fit next to the author's open programs.

![The pictures that the twelve games took of themselves at the end of their tests](step-8-twelve-games.png)

## What was run

`tools/many_games.py` starts the games one after another as copies, without Gradle, through one MCP server with `--max-games 12`. Then all tests run at the same time: move a stack into a chest, make planks, smelt an ingot, shoot a bow, pull a lever, open a door, rename an item on an anvil, walk onto a pressure plate, eat, change a setting, spawn a pig, and empty a bucket.

Ten tests ask the world or the inventory for the result. The other two, the anvil and the setting, can only be read from the screen. Each game also writes a mark into its chat; at the end only its own mark may be there, and its picture must come from its own run folder. Meanwhile `mc_status` is asked for all games, with a pause of a second between requests.

| Games | Versions | Passed | Tests took | Least free memory | Slowest `mc_status` |
|---|---|---|---|---|---|
| 2 | 26.4.1, 1.20.4 | 2 | 6 s | 8.2 GB | 0.11 s |
| 4 | 26.4.1, 1.20.4, 1.21.1, 1.20.1 | 4 | 17 s | 5.9 GB | 0.07 s |
| 6, tests 7 to 12 | 1.20.4 (2), 1.21.1 (2), 1.20.1, 26.4.1 | 6 | 7 s | 3.4 GB | 0.19 s |
| 8 | 26.4.1, 1.20.4, 1.21.1, 1.20.1, and 1.12.2 (4) | 8 | 17 s | 3.6 GB | 0.31 s |
| **12** | 1.12.2 | **12** | 17 s | 3.5 GB | 0.11 s |

The first rounds ran with a script that the review below made stricter. The rounds with 6 and 12 games ran with the final one.

The goals from the design:

| Goal | Result |
|---|---|
| All twelve finish their own test with the right result | Yes |
| No action reaches the wrong game | No sign of it: each action had its effect in its own game, and no chat had the mark of another game |
| No crash | None in the rounds above. All games closed by themselves |
| Status within 2 seconds | Yes, 0.31 s at most |

## Memory decides

Before the first game about 10.7 GB were free. This is what a small game costs (window 480×270, view distance 4, no sound, 30 frames per second):

| Version | Smallest heap that worked | Heap that failed | Memory of the process | Free memory it took |
|---|---|---|---|---|
| 1.12.2 | 320 MB | not looked for | 0.6 GB | about 0.6 GB |
| 1.20.1, 1.20.4, 1.21.1 | 768 MB | 640 and 512 MB on 1.20.4 | 1.4 to 1.7 GB | 0.9 to 1.5 GB |
| 26.4.1 | 768 MB | not looked for | 1.8 GB | 0.9 to 1.5 GB |

- With a normal 1 GB heap and Java's default settings, 1.20.4 took 2.1 GB. The script uses a smaller heap, one garbage collector thread, less compiled code and a heap that shrinks again. How much each of them saves wasn't measured alone.
- Two rounds stopped early, at 6 of 8 newer games and at 11 of 12 games of 1.12.2, before the heaps were made to shrink. The limit is the bridge's own: no start without Gradle with less than 4 GB free. It worked as meant, and the games that ran finished their tests. It wasn't loosened for this test.
- Twelve games of 1.20 or newer need about 18 GB of free memory by this count. That needs most other programs closed, or a PC with 64 GB. Not tried.

## What else came out

- A heap that is too small doesn't always end the game. With 512 MB, 1.20.4 hung with `OutOfMemoryError` in its log, and `mc_start` went on waiting. `mc_stop` cancels it.
- Idle Gradle programs of earlier builds took about 4 GB. `gradlew --stop` frees that before a round with many games. It also ends builds that other programs run with the same Gradle version, so look first.
- Forge and NeoForge open their window before they read the size in `options.txt`, so the script sets the size itself.

## How far this can be trusted

- One PC, and one or two runs for each row. All three runs with twelve games were right in every test.
- The tests are short. Nothing here says how twelve games behave for an hour.
- One script gave the orders. Twelve agents with a session each weren't tried; the bridge lets only one server have more than two games.
- 26.4.1 ran as one game among eight. Its [waits for the graphics card](step-6.md#known-limits) didn't show here, but several games of it weren't tried.

## What the review found

A fresh reviewer read the script, this page and two small changes of this step. Fixed, with a test first where code changed:

- **A way around the limit on JVM arguments.** This page told authors to allow `-XX:`. With `-XX:OnOutOfMemoryError=<command>`, an agent could then have run any program. The bridge now refuses this argument and three others like it, whatever the profile allows, and this page names only what the script needs.
- The script could move a window of another program with "Minecraft" in its title. It now asks the game itself for its process.
- Fewer games than asked for, or a status request that never came back, counted as passed.
- The tests of the chest and the furnace now also ask the world, and the last six tests ran on newer versions too.
- The copies of the script have numbers of their own, 81 to 92, so an agent's `copy = 1` doesn't get a tiny window without sound.
- A short form of a task, such as `:runCl`, is refused at once. Before, the start waited 15 minutes for an agent that never came.

## Try it

```
uv run --project server python tools/many_games.py forge-1.12.2@320M --rounds 12
```

The profile needs a `world`, one normal start that `mc_stop` ended, and this:

```toml
allowed_jvm_args = ["-Xms", "-Xmx", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=", "-XX:MinHeapFreeRatio=", "-XX:MaxHeapFreeRatio="]
```

The windows open behind yours in a 4×3 grid; bring them to the front to watch. Since [the show](show.md), four games start at a time (`--at-once`), and a start needs less free memory if the game is small.

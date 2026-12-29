# Results of step 8: twelve games at once

2026-12-28, Windows 11, 32 GB memory, 28 threads, graphics card with 8 GB. **Twelve games ran at once, each with a test of its own, and all twelve got the right result.** They were 1.12.2, the version that needs the least memory. Eight games of all five supported versions passed as well. More games of newer versions didn't fit next to the author's open programs.

![The pictures that the twelve games took of themselves at the end of their tests](step-8-twelve-games.png)

## What was run

`tools/many_games.py` starts the games one after another as copies, without Gradle, through one MCP server with `--max-games 12`. Then all tests run at the same time: move a stack into a chest, make planks, smelt an ingot, shoot a bow, pull a lever, open a door, rename an item on an anvil, walk onto a pressure plate, eat, change a setting, spawn a pig, and empty a bucket.

Where possible a test asks the world for its result, not the screen. Each game also writes a mark into its chat. At the end, a game may show only its own mark, and its own picture. `mc_status` for all games is asked every second meanwhile.

| Games | Versions | Passed | Tests took | Least free memory | Slowest `mc_status` |
|---|---|---|---|---|---|
| 2 | 1.20.4, 1.21.1 | 2 | 6 s | 7.1 GB | 0.10 s |
| 4 | 1.20.4 (2), 1.21.1, 1.20.1 | 4 | 17 s | 4.7 GB | 0.58 s |
| 6, asked for 8 | 1.20.1, 1.20.4, 1.21.1, two each | 6 | 17 s | 3.2 GB | 0.25 s |
| 8 | 26.4.1, 1.20.4, 1.21.1, 1.20.1, and 1.12.2 (4) | 8 | 17 s | 3.7 GB | 0.14 s |
| 11, asked for 12 | 1.12.2 | 11 | 17 s | 3.9 GB | 0.25 s |
| **12** | 1.12.2 | **12** | 17 s | 3.5 GB | 0.13 s |

The goals from the design:

| Goal | Result |
|---|---|
| All twelve finish their own test with the right result | Yes |
| No action reaches the wrong game | Yes: right marks in every chat, right result in every world |
| No crash | None in the rounds above. All games closed by themselves |
| Status within 2 seconds | Yes, 0.58 s at most |

## Memory decides

Before the first game about 10.7 GB were free. This is what a small game costs (window 480×270, view distance 4, no sound, 30 frames per second):

| Version | Smallest heap that worked | Heap that failed | Memory of the process | Free memory it took |
|---|---|---|---|---|
| 1.12.2 | 320 MB | not looked for | 0.6 GB | about 0.6 GB |
| 1.20.1, 1.20.4, 1.21.1 | 768 MB | 640 and 512 MB on 1.20.4 | 1.4 to 1.7 GB | 1.0 to 1.4 GB |
| 26.4.1 | 768 MB | not looked for | 1.8 GB | about 1.0 GB |

- With a normal 1 GB heap and Java's default settings, 1.20.4 took 2.1 GB. One garbage collector thread, less compiled code and a heap that shrinks again make the difference. The settings are in the script.
- The limit that stopped rounds early is the bridge's own: no start without Gradle with less than 4 GB free. It worked as meant, and the games that ran finished their tests. It wasn't loosened for this test.
- Twelve games of 1.20 or newer need about 18 GB of free memory by this count. That needs most other programs closed, or a PC with 64 GB. Not tried.

## What else came out

- A heap that is too small doesn't always end the game. With 512 MB, 1.20.4 hung with `OutOfMemoryError` in its log, and `mc_start` went on waiting. `mc_stop` cancels it.
- Idle Gradle programs of earlier builds took about 4 GB. `gradlew --stop` frees that before a round with many games.
- Forge and NeoForge open their window before they read the size in `options.txt`, so the script sets the size itself.

## How far this can be trusted

- One run for most rows, on one PC. The twelve games ran once with all tests right; the runs before it, with 11 games, showed mistakes in the script, or stopped at the memory limit.
- The tests are short. Nothing here says how twelve games behave for an hour.
- One script gave the orders. Twelve agents with a session each weren't tried; the bridge lets only one server have more than two games.
- 26.4.1 ran as one game among eight. Its [waits for the graphics card](step-6.md#known-limits) didn't show here, but several games of it weren't tried.

## Try it

```
uv run --project server python tools/many_games.py forge-1.12.2@320M --rounds 12
```

The profile needs a `world`, one normal start that `mc_stop` ended, and `allowed_jvm_args = ["-Xm", "-XX:"]`. The windows open behind yours in a 4×3 grid; bring them to the front to watch.

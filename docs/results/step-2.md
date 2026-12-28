# Results of step 2: quiet, reliable start and stop, and the first MCP tools

2026-12-28, Windows 11, 32 GB memory. **A coding agent can start, watch and stop dev clients on five versions, including Forge 1.20.1 and NeoForge 1.21.1.**

## Real games

| Check | 1.12.2 Forge | 1.20.1 Forge | 1.20.4 Fabric | 1.21.1 NeoForge | 26.4.1 Fabric |
|---|---|---|---|---|---|
| Start, status, click, two pictures, stop | pass | pass | pass | pass | pass |
| Start until title screen | 17–35 s | 37–48 s | 59–68 s | 34–42 s | 26–40 s |
| The window opens behind the author's and takes no focus | pass since the fix below | pass | pass | pass | pass |
| Ignored input: posted mouse click and Esc do nothing, the bridge's click works, the X button closes the game | pass | not run | pass | pass | only the bridge's click and the X button |
| Crash while running, reported with its crash report | not run | not run | not run | pass | not run |
| Crash while loading, reported with its crash report | not run | pass | not run | pass | not run |
| Frozen process: `not_responding`, then ended and said so | not run | pass | not run | not run | not run |
| Client leaves during a start: nothing stays | not run | not run | not run | not run | pass |

- "Ignored input" was checked with Windows messages sent only to the game's window. The same click and key did work with the option off, except on 26.4.1: SDL takes them only for the window in front, so that needs a person.
- On 1.12.2 the new window took the focus once in 13 starts. The cause: LWJGL 2 changes the frame of a new resizable window, and Windows then activates it. With the real LWJGL 2.9.4 on a separate desktop, the old agent's window became active in 3 of 3 runs, the fixed one's in 0 of 3. Three more real starts were quiet too.
- **Open: `ignore_input` on 26.4.1** needs one try by a person.
- A window may cover the author's for a moment before it goes to the back: 0.04 s in the measured start.
- Claude Code 2.1.354 listed the profiles through the server. Starting a game was tested with the SDK's own client.

## Why Java modules don't get in the way

Minecraft's own jars have no `module-info`, so Forge and NeoForge load them as automatic modules, and those are open to reflection. A mod or library with its own `module-info` could still block its private members. That isn't tested.

## What the review found

A fresh reviewer read the whole step. Fixed, each with a test that failed first:

- **A world could lose its unsaved changes.** A game that didn't answer was judged by its last known state, so a world opened since then got 20 seconds instead of 60. The time also ran while the game hadn't even heard the request. A frozen game now takes 60 seconds to end.
- A game whose status failed was never asked to close, and a busy game could lose a request it had accepted.
- On a version with missing names, the game was ended without asking. It now keeps running, and the author is asked to close it.
- A start cancelled in its last moment left the game running.
- A server killed early in a start kept its slots for good.
- Smaller ones: a wrong exit code for an early crash, two servers taking over the same dead lock, and a crash told as `start_cancelled`.

Not changed:

- `loading_world` is never reported.
- With the bridge, a game never captures the mouse, and no profile option turns that back on.
- A mod whose own native code calls GLFW gets past `ignore_input` and the free mouse.
- Two servers could still take over the same dead lock if both do it within the same moment.

## What went wrong on the way

- **The PC ran out of virtual memory** while a game, a review and the author's programs ran together, and the author's editor crashed. The launcher had only looked at free physical memory. It now also counts what Windows lets programs reserve.
- A loading game can need more than a second for one answer. The window was only sent back between answers, so it covered the author's for 1.2 s. Windows are now watched on their own.
- One agent test failed in about 1 of 5 runs, because Windows kept the output file of a killed test program open. The program now closes normally: 20 of 20 runs passed.

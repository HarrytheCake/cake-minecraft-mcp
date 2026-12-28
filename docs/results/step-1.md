# Results of step 1: does one Java agent work from 1.12.2 to 26.4.1?

2026-12-28, Windows 11, 32 GB memory. **Yes: the same jar works on all three test versions.**

## Checks on the real games

| Check | 1.12.2 Forge, Java 8 | 1.20.4 Fabric | 26.4.1 Fabric, Java 25 |
|---|---|---|---|
| Mod project | `testbeds/forge-1.12.2` | an existing mod, not changed | `testbeds/fabric-26.4.1` |
| Input library | LWJGL 2 | GLFW | SDL |
| Start until title screen | 8–17 s | 17–38 s | 12–34 s |
| Slowest of 20 status answers | 110 ms | 36 ms | 35 ms |
| Click in the corner does nothing | pass | pass | pass |
| Click on Options opens it | pass | pass | pass |
| Two pictures, checked by eye | pass | pass | pass |
| Minimised window gives a clear error | pass | not run | pass |
| New world, reached only by clicks | pass | not run | pass |
| Game closes by itself on stop | pass | pass | pass |
| Mouse stays free with the game in front and in a world | not run | not run | pass |
| Two games at once, with 1.20.4 | pass | – | pass |

The mouse check: the author clicked into the world and moved the mouse. In 300 of 300 measurements with the game in front, the mouse wasn't locked, and in 100 of them the pointer was outside the window.

Two games at once: both ran all checks at the same time, and a click in one never changed the screen of the other.

Start times are from Gradle's start to the title screen, with everything already downloaded and compiled. The longest ones include starting Gradle itself.

## Memory

Highest values up to the title and options screens, without a world:

| Process | In memory | Reserved |
|---|---|---|
| 1.12.2 game | 1.2 GB | 2.3 GB |
| 1.20.4 game | 1.4 GB | 1.8 GB |
| 26.4.1 game | 1.2 GB | 2.0 GB |
| Gradle daemon, one per project setup | 0.4–0.6 GB | 0.5–0.7 GB |
| Gradle client, one per game | 0.1 GB | 0.2 GB |

For the planned twelve-game test that means about 17 GB for the games alone, before any world is open. It needs small settings for each game and shared Gradle daemons.

## Checks without a game

- 61 agent tests on each of Java 8, 17, 21 and 25; 57 launcher tests. Three of those use a real Gradle and the real agent with a stand-in game.
- The input change was applied to the real library classes of LWJGL 2.9.4, 3.3.1, 3.3.2, 3.3.3, 3.4.1 (GLFW) and 3.4.3 (SDL). Every method was found, and Java's own check accepted the result.

## Still open

| What | Why |
|---|---|
| The mouse check on 1.12.2 and 1.20.4 | Passes with stand-in libraries. It needs a person at the PC |
| Memory with a world open | Not measured |
| Forge and NeoForge from 1.17 on (Java modules) | Not part of step 1 |
| Vulkan on other graphics cards, macOS, Linux | Not part of step 1 |

## What we learned

- **Title screens differ.** The Options button sits 12 GUI pixels lower in 26.4.1 than in 1.20.4. Later tools should find buttons by their text, not by position.
- **1.12.2 reads the mouse only 20 times a second.** A click waits until the game has read it before it reports the result.
- **A picture shows the last drawn frame.** The bridge waits 250 ms first. A game below 4 FPS can still give an old picture.
- **RetroFuturaGradle 2.0.10 needs Java 25** and so Gradle 9, although its readme says up to 8.8.
- **A new game window comes to the front.** That can interrupt the author's work.
- **The game still reacts to the author.** The mouse isn't locked any more, but moving or clicking it in the game window can disturb a test. Step 2 should offer to ignore it.

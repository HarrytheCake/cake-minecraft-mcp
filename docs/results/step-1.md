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

Start times are from Gradle's start to the title screen, with everything already downloaded and compiled. The longest ones include starting Gradle itself.

## Checks without a game

- 61 agent tests on each of Java 8, 17, 21 and 25; 55 launcher tests. Three of those use a real Gradle and the real agent with a stand-in game.
- The input change was applied to the real library classes of LWJGL 2.9.4, 3.3.1, 3.3.2, 3.3.3, 3.4.1 (GLFW) and 3.4.3 (SDL). Every method was found, and Java's own check accepted the result.

## Still open

| What | Why |
|---|---|
| Two games at once (1.20.4 + 26.4.1, 1.20.4 + 1.12.2) | Passes with stand-in games. Too little free memory for the real ones that day |
| Memory used by a game and by Gradle | Measured together with the two games |
| The real mouse stays free while the game is in front and in a world | Passes with stand-in libraries. In the real runs the game wasn't the front window long enough |
| Forge and NeoForge from 1.17 on (Java modules) | Not part of step 1 |
| Vulkan on other graphics cards, macOS, Linux | Not part of step 1 |

## What we learned

- **Title screens differ.** The Options button sits 12 GUI pixels lower in 26.4.1 than in 1.20.4. Later tools should find buttons by their text, not by position.
- **1.12.2 reads the mouse only 20 times a second.** A click waits until the game has read it before it reports the result.
- **A picture shows the last drawn frame.** The bridge waits 250 ms first. A game below 4 FPS can still give an old picture.
- **RetroFuturaGradle 2.0.10 needs Java 25** and so Gradle 9, although its readme says up to 8.8.
- **A new game window comes to the front.** That can interrupt the author's work.

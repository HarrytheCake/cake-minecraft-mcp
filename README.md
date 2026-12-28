# cake-minecraft-mcp

Lets a coding agent start, watch and stop a Minecraft **dev client** while you work on a mod. Clicking and looking come next.

**Early test, Windows only for now.** macOS and Linux are [planned](docs/DESIGN.md#macos-and-linux). See the [design](docs/DESIGN.md) and the results of [step 1](docs/results/step-1.md) and [step 2](docs/results/step-2.md).

## What works

| Minecraft | Loader | Java | Input library | Start and stop | Click* | Screenshot* |
|---|---|---|---|---|---|---|
| 1.12.2 | Forge | 8 | LWJGL 2 | ✔ | ✔ | ✔ |
| 1.20.1 | Forge | 17 | GLFW | ✔ | ✔ | ✔ |
| 1.20.4 | Fabric | 17 or newer | GLFW | ✔ | ✔ | ✔ |
| 1.21.1 | NeoForge | 21 | GLFW | ✔ | ✔ | ✔ |
| 26.4.1 | Fabric | 25 | SDL, Vulkan | ✔ | ✔ | ✔ |

\* Only in the test program so far. The MCP server gets them together with a check that refuses multiplayer.

Other versions need a names file in `agent/src/main/resources/names/`. The same jar runs on all of them.

## How it works

1. The launcher runs your project's own Gradle run task and adds the agent with `-javaagent`. Your project's files stay as they are.
2. The agent opens a small web server for this PC only and tells the launcher its port.
3. Clicks go through the game's input library, so your mouse isn't used. Screenshots come from the game's own function, so other windows may cover the game.

## Set up with Claude Code

You need Windows, JDK 21 to build, [uv](https://docs.astral.sh/uv/) and a mod project that starts with `gradlew runClient`.

1. Clone this repo and build the agent: `gradlew :agent:shadowJar`
2. Copy [profiles/example.toml](profiles/example.toml) to `.cake-minecraft-mcp/profiles/<name>.toml` in your user folder and change it for your project.
3. Add the server, with the path of your clone:

```
claude mcp add --scope user cake-minecraft-mcp -- uv run --project <clone>/server python -m cake_minecraft_mcp
```

Other MCP clients need the same command, `uv run --project <clone>/server python -m cake_minecraft_mcp`.

| Tool | What it does |
|---|---|
| `mc_start` | Starts a profile's game and returns once it shows a screen. A failed build or a crash comes back with the log lines or the crash report |
| `mc_status` | What each game is doing: title screen, menu, in a world, frozen or crashed. Without a game, it lists your profiles |
| `mc_stop` | Closes a game and says whether it closed by itself |

**The game stays out of your way.** New windows open behind yours and don't take the focus. Set `quiet_start = false` in the profile to see them at once. With `ignore_input = true` the game also ignores your real mouse and keyboard.

## Test a version

```
uv run --project server python -m cake_minecraft_mcp.probe path/to/profile.toml --checks status,click,screenshot
```

Give two profiles to test two games at once.

## Safety

- Only programs on this PC can connect, and only with the session's secret token.
- It ends only games it started itself: process number and start time must both match.
- In the run folder it changes five entries of `options.txt` and keeps a copy of your first one as `options.txt.before-bridge`.
- A coding agent can only start your profiles. It can't pass its own command.
- When the session ends, its games are closed. An open world gets up to 60 seconds to save. A game that can't be asked to close, on a version we don't fully know, keeps running for you to close.
- At most two dev clients run at once, and none starts with less than 6 GB of free memory.
- For dev clients only. It isn't made for normal play or for servers of others.

## Tests

```
gradlew :agent:testAll                            # needs JDK 8, 17, 21 and 25; run it before pytest
uv run --project server --extra test pytest server/tests
```

## Licence

Apache-2.0. The agent jar contains [ASM](https://asm.ow2.io/) (BSD 3-Clause, see `META-INF/LICENSE-ASM.txt` in the jar).

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.

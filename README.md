# cake-minecraft-mcp

Lets a coding agent start, look at, click in and stop a Minecraft **dev client** while you work on a mod.

**Early test, Windows only for now.** macOS and Linux are [planned](docs/DESIGN.md#macos-and-linux). So far there's a Java agent, a launcher and a test program. The MCP server that a coding agent talks to comes next. See the [design](docs/DESIGN.md) and the [results of step 1](docs/results/step-1.md).

## What works

| Minecraft | Loader | Java | Input library | Start and stop | Click | Screenshot |
|---|---|---|---|---|---|---|
| 1.12.2 | Forge | 8 | LWJGL 2 | ✔ | ✔ | ✔ |
| 1.20.4 | Fabric | 17 or newer | GLFW | ✔ | ✔ | ✔ |
| 26.4.1 | Fabric | 25 | SDL, Vulkan | ✔ | ✔ | ✔ |

Other versions need a names file in `agent/src/main/resources/names/`. The same jar runs on all of them.

## How it works

1. The launcher runs your project's own Gradle run task and adds the agent with `-javaagent`. Your project's files stay as they are.
2. The agent opens a small web server for this PC only and tells the launcher its port.
3. Clicks go through the game's input library, so your mouse isn't used. Screenshots come from the game's own function, so other windows may cover the game.

## Try it

You need Windows, JDK 21 to build, [uv](https://docs.astral.sh/uv/) and a mod project that starts with `gradlew runClient`.

```
gradlew :agent:shadowJar
uv run --project server python -m cake_minecraft_mcp.probe path/to/profile.toml --checks status,click,screenshot
```

Copy [profiles/example.toml](profiles/example.toml) for the profile. Give two profiles to test two games at once.

## Safety

- Only programs on this PC can connect, and only with the session's secret token.
- It ends only games it started itself: process number and start time must both match.
- In the run folder it changes five entries of `options.txt` and keeps a copy of your first one as `options.txt.before-bridge`.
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

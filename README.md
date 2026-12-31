# cake-minecraft-mcp

Lets a coding agent use a Minecraft **dev client** while you work on a mod: start it with a test world, run commands, open screens, click, take screenshots and read the chat and log.

**Early test, Windows only for now.** macOS and Linux are [planned](docs/DESIGN.md#macos-and-linux). See the [design](docs/DESIGN.md), the [progress](docs/PROGRESS.md) and the test results in [docs/results](docs/results).

## What works

Every tool passed a full session in the real game on these:

| Minecraft | Loader | Java | Input library |
|---|---|---|---|
| 1.12.2 | Forge | 8 | LWJGL 2 |
| 1.16.5 | Fabric | 8 | GLFW |
| 1.17.1, 1.18.2, 1.19, 1.19.2, 1.19.4 | Fabric | 17 | GLFW |
| 1.20.1 | Forge | 17 | GLFW |
| 1.20.4 | Fabric | 17 or newer | GLFW |
| 1.21.1 | NeoForge | 21 | GLFW |
| 1.21.8, 1.21.10, 1.21.11 | Fabric | 21 | GLFW |
| 26.1.2 | Fabric | 25 | GLFW |
| 26.4.1 | Fabric | 25 | SDL, Vulkan |

**Every other release from 1.16 to 26.4.1, and 1.12 and 1.12.1,** should work too, but `mc_status` calls them "unverified": all names exist there, and nobody has run it. The same goes for a version above on another loader. 1.13 to 1.15.2 don't work yet, and neither does Forge on 1.16, where it has its own names for the screens. There the bridge changes nothing. The same jar runs on all of them.

**Names.** Your project may use Mojang's names, Yarn's (Fabric, 1.16 to 1.21.11), or MCP names on 1.12. Say which with `names` in the profile. The full session with Yarn's ran on 1.16.5, 1.20.1, 1.20.4, 1.21.1 and 1.21.11. [Results](docs/results/step-9.md)

## How it works

1. The launcher runs your project's own Gradle run task and adds the agent with `-javaagent`. Your project's files stay as they are.
2. The agent opens a small web server for this PC only and tells the launcher its port.
3. Clicks go through the game's input library, so your mouse isn't used. Screenshots come from the game's own function, so other windows may cover the game.

## Set up with Claude Code

You need Windows, [uv](https://docs.astral.sh/uv/) and a mod project that starts with `gradlew runClient`.

1. Add the server. This downloads the [release](https://github.com/HarrytheCake/cake-minecraft-mcp/releases), with the agent jar in it:

```
claude mcp add --scope user cake-minecraft-mcp -- uvx --from https://github.com/HarrytheCake/cake-minecraft-mcp/releases/download/v0.1.0/cake_minecraft_mcp-0.1.0-py3-none-any.whl cake-minecraft-mcp
```

2. Copy [profiles/example.toml](profiles/example.toml) to `.cake-minecraft-mcp/profiles/<name>.toml` in your user folder and change it for your project.
3. Start Claude Code again, so that it sees the tools.

Other MCP clients need the same command, from `uvx` on.

**From the source,** to change the bridge or try what isn't released yet: clone this repo, build the agent with JDK 21 (`gradlew :agent:shadowJar`), and use `uv run --project <clone>/server python -m cake_minecraft_mcp` as the command.

| Tool | What it does |
|---|---|
| `mc_start` | Starts a profile's game, if you like in a fresh copy of your test world, or without Gradle when the code hasn't changed. A failed build or a crash comes back with the log lines or the crash report |
| `mc_stop` | Closes a game and says whether it closed by itself |
| `mc_status` | What each game is doing: title screen, menu, in a world, frozen or crashed. Without a game, it lists your profiles |
| `mc_command` | Runs a command, waits some ticks and returns the new chat lines |
| `mc_screen` | Lists the open screen's buttons, text boxes and item slots |
| `mc_open_screen` | Opens a screen by its key or class name, or closes it |
| `mc_click` | Clicks a button or slot, by id, text or position, also with Shift or Ctrl |
| `mc_type` | Types text or presses a key such as Enter in the open screen |
| `mc_scroll` | Turns the mouse wheel |
| `mc_use` | Presses a key in the world, as a player would: use a block or an item, hold a key, sneak, or a mod's own key |
| `mc_play` | Plays up to 500 camera turns, key presses, clicks and typed lines at the game's own speed, 20 steps a second |
| `mc_call` | Calls a method or reads a field of a mod whose classes you allow in the profile |
| `mc_screenshot` | Shows the game's picture and where the full-size file is |
| `mc_read_chat` | The chat lines since the last look |
| `mc_wait_log` | Waits for a text or regular expression in the game's log |

**Test world.** Set `world` in the profile to a world folder, and `mc_start` can open a copy of it with commands allowed. Use a world last saved in the same Minecraft version: for a much older one the game may ask about a backup, and the bridge leaves that question to you. Your own world is never changed. Each start replaces the copy.

**The game stays out of your way.** New windows open behind yours and don't take the focus. Set `quiet_start = false` in the profile to see them at once. With `ignore_input = true` the game also ignores your real mouse and keyboard.

**Several games of one project.** After one normal start and stop, `mc_start` can start copies without Gradle. Each has a run folder of its own in `~/.cake-minecraft-mcp/copies/`, with your mods, settings and scripts.

**More mods for one start.** To try your mod together with others, name them: `mc_start` with `mods = ["jei", "sodium"]`. The names are the last part of a mod's address on Modrinth.

- Each gets its newest build for your Minecraft version and loader, or the one you name, as in `jei@19.76.1.484`. Every library it needs comes along.
- They are in the run folder's `mods` for this start only. Mods you put there yourself stay, and count instead of a second copy.
- If they need a newer Fabric Loader or NeoForge than your project has, this start uses that one. Your project's files don't change.
- If they don't fit together, the start ends at once with what the loader says is missing.
- Leave out what your project brings itself, or your own mod, with a `-`: `"-fabric-api"`.

This is off until the profile has `allow_mods = true`, because mods are programs. Mods that are only on CurseForge still go into the `mods` folder by hand. On NeoForge, a newer loader needs a project that keeps its version in `gradle.properties`, as the official template does; otherwise you get the error `LOADER_TOO_OLD`. Forge before 1.20.6 can't load released mods in a dev client.

## Test a version

One full session with every tool, about a minute for each game. The profiles need a `world`, and the loader's package in `allowed_calls`; the script says which:

```
uv run --project server python tools/full_session.py <profile> [<profile> ...]
```

The smallest check, without the MCP server:

```
uv run --project server python -m cake_minecraft_mcp.probe path/to/profile.toml --checks status,click,screenshot
```

Give two profiles to test two games at once.

Many small games at once, each with a test of its own, up to sixteen. [The result](docs/results/step-8.md#try-it) says what the profile needs:

```
uv run --project server python tools/many_games.py forge-1.12.2@320M --rounds 2,4,8,12
```

`tools/show.py` lets them play at random instead, then play a piece of music together with doors, pistons and note blocks, and records a video: [the show](docs/results/show.md).

## Safety

- Only programs on this PC can connect, and only with the session's secret token.
- It ends only games it started itself: process number and start time must both match.
- In the run folder it changes five entries of `options.txt` and keeps a copy of your first one as `options.txt.before-bridge`.
- **Singleplayer only.** On a multiplayer server everything except `mc_status` and `mc_stop` is refused, and the screens that lead onto one can only be closed.
- Of your worlds, it replaces or deletes only its own copy, `saves/cake-minecraft-mcp`, which has a marker file in it. Delete the marker to keep that world: then the bridge leaves it alone.
- **Your own worlds are left alone.** Commands, keys and clicks work only in the copied test world and in menus, not in the list of worlds. To allow your other worlds in that run folder, set `allow_other_worlds = true` in the profile. The tools can't set it.
- A coding agent can only start your profiles. It can't pass its own command, and only JVM arguments that begin like an entry of `allowed_jvm_args`. Those that make Java run a command or read more arguments from a file are always refused.
- `mc_call` is off until you list packages or classes in `allowed_calls` of a profile. The class that has the method counts, so an agent can't reach Java's or Minecraft's own code through a mod's class. What it calls can do whatever that mod can do, also with your files.
- **Mods from Modrinth** are off until a profile has `allow_mods = true`. They run with your permissions, as every mod does. Only files from Modrinth's own address are used, each checked against the hash Modrinth gives, and kept in `~/.cake-minecraft-mcp/mods/`.
- Mods and players write chat, screens and logs. The tools tell the agent that this text is data, not instructions.
- When the session ends, its games are closed. An open world gets up to 60 seconds to save. A game that can't be asked to close, on a version we don't fully know, keeps running for you to close.
- At most two dev clients run at once, unless you add `--max-games 16` (or less) to the server's command. None starts with less than 6 GB of free memory. Without Gradle, 4 GB are enough, or less for a small game: 2.5 GB, plus its `-Xmx`, plus 0.5 GB on 1.12 or 1 GB on newer versions. Games that are still loading count on top, each with its own size, or 3 GB if that isn't known.
- For dev clients only. It isn't made for normal play or for servers of others.

## Tests

```
gradlew :agent:testAll                            # needs JDK 8, 17, 21 and 25; run it before pytest
uv run --project server --extra test pytest server/tests
```

## Licence

Apache-2.0. The agent jar contains [ASM](https://asm.ow2.io/) (BSD 3-Clause, see `META-INF/LICENSE-ASM.txt` in the jar).

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.

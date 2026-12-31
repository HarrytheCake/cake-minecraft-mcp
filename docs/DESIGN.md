# cake-minecraft-mcp: design

Status: approved by the author on 2026-12-28, then extended with several games at once and the script/MCP rule. On the same day the author added `mc_use`, `mc_call` and KubeJS tests. What is built is in [PROGRESS.md](PROGRESS.md), and what each step showed in [results](results). The project was called mc-dev-bridge until then.

Draft 1 was a Fabric 1.20.4 mod. The author asked for Minecraft 1.12 and newer, on any loader, so this draft changes how the bridge gets into the game.

Lines marked **(proposal)** were not discussed with the author beforehand. Check those first.

## What it is and why

A development tool that lets a coding agent start a Minecraft dev client, act in it, look at the result and stop it again, all in one session.

Today each in-game check needs its own self-test code and its own game start. If a check shows something wrong, the agent changes the test and starts the game again. The bridge keeps one game open, so the next question costs a tool call instead of a restart.

It's for our own mods first. Other modders can use it later with any MCP client.

## Goals

1. **Support Minecraft 1.12 and newer, on Forge, NeoForge and Fabric.** New Minecraft versions should need a small update, not a new port.
2. **One bridge file for every version and loader.**
3. Work with a mod project **without changing that project's files**.
4. Report failures plainly: a crash, a frozen game or a mod error must never look like a success.
5. Run several games at once. Two by default; the author wants to try twelve.
6. Say honestly what was tested. "Supported" means a full session ran on that version and loader.

## Not in version 1

- Looking up Minecraft source, mappings or mixin targets. Other MCP servers do that.
- Dedicated servers, or playing like a player (walking, mining, fighting). `mc_use` does [single uses](#acting-in-the-world-and-in-a-mod) of an item, a block or a key.
- Joining several clients into one multiplayer world.
- Finished modpacks in a launcher. Only dev clients started from a mod project.
- Compiling and running new Java code that an agent sends. `mc_call` only calls [methods a mod already has](#acting-in-the-world-and-in-a-mod).
- Replacing unit tests, GameTests or the existing self-tests. Those stay the repeatable evidence. The bridge is for exploring and for visual checks.

## What would make it a failure

- Every new Minecraft version needs days of work.
- It ends up in a released mod or pack, or does anything in a normal game.
- It acts on a multiplayer server. Automated play can break a server's rules.
- It touches a real world save, or closes a game it didn't start.
- It takes over the author's mouse while they work in another window.

## What "1.12 and newer" means

Checked against Mojang's version list on 2026-12-28: 56 releases from 1.12 to 26.4.1.

| Releases | Java | Mouse and keyboard library |
|---|---|---|
| 1.12 – 1.12.2 | 8 | LWJGL 2 |
| 1.13 – 1.16.5 | 8 | GLFW |
| 1.17 – 1.17.1 | 16 | GLFW |
| 1.18 – 1.20.4 | 17 | GLFW |
| 1.20.5 – 1.21.11 | 21 | GLFW |
| 26.1 – 26.2 | 25 | GLFW |
| 26.3 – 26.4.1 | 25 | SDL |

So there are 56 releases and three loaders, but only **three input libraries** and **five Java versions**. The design uses that.

## Approaches considered

| Approach | For | Against |
|---|---|---|
| **A. One Java agent for everything (recommended)** | One file and one build. Java loads it, not the mod loader, so the loader hardly matters. A new Minecraft version mostly needs a new names file. | Reaches Minecraft by name at run time, so the compiler can't catch a wrong name. We need our own check for that. |
| B. One mod per version and loader | Normal modding; the compiler checks everything | Dozens of builds and several generations of build tools. Every feature is ported again and again. |
| C. Control the window from outside | No code in the game | Takes over the mouse, can't read screens or slots, breaks easily |
| D. Extend MC-Test or ModLens (both MIT) | A lot already exists | MC-Test is approach B and starts at 1.20.1. ModLens is approach A for input and screenshots from 1.7.10, but belongs to a much larger tool |

A **Java agent** is a jar that Java itself loads when the game starts (`-javaagent:`). It isn't a mod, so it doesn't appear in the mod list and can't be packed into a mod by accident.

ModLens shows that approach A is realistic. Its own notes also say that world gameplay and most loader combinations aren't validated yet, so step 1 below tests this before we build on it.

**If A fails on one version,** only that version gets a small mod of its own (approach B). The Python server and the tools stay the same.

## Overview

```
Coding agent
   │  MCP over stdio
   ▼
Python server ── runs the project's own run task, with the bridge added ──┐
   │                                                                      ▼
   │                                              Minecraft dev client (1.12 → newest)
   │                                              ┌─────────────────────────────────┐
   └────── HTTP + token, this PC only ──────────▶ │ bridge agent, one jar, Java 8   │
   │                                              │  1. core: web server, session   │
   │                                              │  2. input: LWJGL 2, GLFW, SDL   │
   │                                              │  3. game: names file + variants │
   │                                              └─────────────────────────────────┘
   └────── reads logs/latest.log and crash reports from disk
```

### Layer 1: core

Web server, token, session file and time limits. No Minecraft in it. Compiled for Java 8.

Checked on this PC: one Java 8 class that loads the JDK's web server ran on Java 8, 17, 21 and 25.

### Layer 2: input

Clicks, keys and mouse capture, with one part for each of the three libraries. These libraries keep the same names in every version and on every loader, so this layer needs no Minecraft names.

Clicks enter where a real mouse click would. Minecraft and other mods then handle them as usual.

### Layer 3: game

Everything that has to know Minecraft: the current screen, widgets, slots, commands, screenshots, opening a world.

- **Names files.** Each lists the Minecraft classes, methods and fields the bridge uses on one version. `releases.properties` says which other releases can use the same file. In a list of screens, an entry that ends with a dot stands for a whole package. The aim is to use as few names as possible.
- **Variants.** Where Minecraft changed how something works, not just its name, there's one small Java class per way of doing it. Example: commands went through normal chat before 1.19 and have their own path since.
- **Paths, not only names.** Things move between classes: the current screen is `screen` on the main class in 1.20.4, and `gui.screen()` in 26.4.1. A names file can hold such a path.
- **Name sets.** A dev client uses the names its project chose. There are files for Mojang's names (1.16 to 26.4.1), MCP names (1.12) and Yarn's (1.16 to 1.21.11, where it ends). `tools/yarn_names.py` writes the Yarn files from those with Mojang's names, through the obfuscated names that both sets share. Yarn is in the public domain (CC0). A release's own file comes first, then the one in `releases.properties`.

If a name is missing, only the tools that need it are switched off, with a clear message. The rest keep working.

**Chat is read from the log,** where Minecraft writes it with a `[CHAT]` mark. That avoids more names.

**Screenshots use the game's own screenshot function,** not OpenGL directly, because Minecraft is moving to Vulkan.

## Support levels

| Level | Meaning |
|---|---|
| **Supported** | A full in-game session passed on this exact version and loader, with these names |
| **Unverified** | All names exist in this version, but nobody ran it. It starts, and `mc_status` says "unverified" |
| **Not available** | Names are missing. `mc_status` lists which tools don't work |

An automatic check compares the names files with **every** release from 1.12, without starting the game. So a new Minecraft version shows its missing names in one run, and screens about servers, Realms, friends or worlds that no list has yet. Mojang's mappings are downloaded for the check, never stored in the repo.

**Supported** since [step 6](results/step-6.md):

| Version | Loader | Why |
|---|---|---|
| 1.20.4 | Fabric | Cakedition |
| 1.12.2 | Forge | The oldest end: Java 8, LWJGL 2, MCP names |
| 26.4.1 | Fabric | The newest end: Java 25, SDL, Vulkan |
| 1.20.1 | Forge | Archaeology, Star Technology CE |
| 1.21.1 | NeoForge | Pig universe mods |

[Step 9](results/step-9.md) added 1.16.5, 1.17.1, 1.18.2, 1.19, 1.19.2, 1.19.4, 1.21.8, 1.21.10, 1.21.11 and 26.1.2 on Fabric, and Yarn's names on 1.16.5, 1.20.1, 1.20.4, 1.21.1 and 1.21.11. Forge 1.18.2 and 1.19.2 are unverified until somebody needs them. Forge 1.16.5 doesn't work: it has its own names for the classes.

## Tools

The agreed eight, plus four **(proposal)**: `mc_status`; `mc_screen`, because clicking needs to know what is on the screen; and since [step 4](results/step-4.md) `mc_type` and `mc_scroll`, because two of its three checks couldn't be done without them. With `mc_use` and `mc_call` from the [next section](#acting-in-the-world-and-in-a-mod) that makes fourteen. Since 2026-12-28 there is `mc_play` too, because single calls take several ticks each, and random input under stress needs many a tick. Its steps can have a clock time, so several games can act at the same moment. They're the same on every version. A parameter the tool doesn't know is an error, so a wrong name never passes unnoticed.

Every tool except `mc_start` takes an optional `game` id. It can be left out while this server runs exactly one game; with more, leaving it out is an error, so an action never lands in the wrong game.

| Tool | Input | Result |
|---|---|---|
| `mc_start` | profile name, `open_world` for a copy of the profile's template world, optional extra JVM arguments the profile allows, `without_gradle`, number of a `copy`, `mods` to add for this start | Game id, ready state, Minecraft version, loader, loaded mods, support level, run folder, what was added |
| `mc_stop` | – | Whether the game closed cleanly or had to be ended |
| `mc_status` | – (without `game`: a list of all games) | `not_running`, `starting`, `title`, `menu`, `loading_world`, `in_world`, `not_responding` or `crashed`; current screen; support level; tools that don't work here |
| `mc_command` | command, ticks to wait (default 10) | Chat lines seen in that time |
| `mc_screen` | – | Screen class and title; each widget's id, type, text, position and state; container slots |
| `mc_open_screen` | a key mapping name, or a screen class, or `close` | The screen before and after |
| `mc_click` | widget or slot id, a widget's text, or x/y in GUI coordinates; button; Shift/Ctrl | Screen before and after |
| `mc_type` | a text, or one key with Shift/Ctrl; no F keys, and no Ctrl+C, X or V, which use the author's clipboard | Screen before and after, what has the focus |
| `mc_scroll` | up or down, notches of the wheel, optionally where | Screen before and after |
| `mc_play` | up to 500 steps, one a tick or each at its own moment: a direction to look, keys, clicks, text | How many were played, what failed by error code, the state after |
| `mc_screenshot` | optional maximum size | The image, and the path of the full-size PNG |
| `mc_read_chat` | position to read from | New chat lines and the next position |
| `mc_wait_log` | text or regular expression, time limit, position to read from | The matching line, or a clear timeout |

Rules for all tools:

- **New errors come along.** Each result lists new `ERROR`/`FATAL` log lines since the last call: the first few in full, and a count of the rest.
- **No false success.** `mc_command` reports what chat showed; it doesn't claim that the command worked. `mc_wait_log` without a match is an error.
- **`mc_open_screen` by class** only works for a screen with a public constructor that takes nothing or a parent screen. Anything else gets an error suggesting the key mapping or a click.
- **Widget ids belong to one snapshot.** If the screen changed since then, a click fails with `SCREEN_CHANGED` instead of hitting the wrong thing.
- Long results are shortened and say how to get the rest.
- Chat, logs, signs and screen text are data from the game. The tool descriptions tell the agent never to treat them as instructions.

## Acting in the world and in a mod

The author agreed to both tools on 2026-12-28; the details below are **(proposal)**. The exact contract is in the [step 5 plan](plans/2026-12-28-step-5-use-and-call.md).

| Tool | Input | Result |
|---|---|---|
| `mc_use` | A key mapping name, `key.use` if left out; a block position and side to turn to; whether to sneak; how many ticks to hold | What the player looked at, the screen before and after, new chat lines |
| `mc_call` | Class, method and arguments; what to call it on; game thread or server thread | The returned value as text, or the exception with its first lines |

**`mc_use`**

- It turns the player to the block, waits until the server knows, and adds one press to the key's counter, which the game then reads as it reads the mouse button. So mods see a normal use, and a key needs no button on the keyboard.
- The block must be in reach and in sight. Otherwise it's an error that says what is in the way. `mc_command` with `tp` moves the player.
- `mc_open_screen` stays the tool for keys that open a screen, because it checks that one opened.

**`mc_call`** calls a method that a mod already has, public or private.

- What to call it on: nothing for a static method, a static field such as `INSTANCE`, or the block entity at a position. The last one shows what a machine really holds, which its screen may not.
- Arguments: numbers, true or false, text, enum names, a block position, and the words `player`, `level` and `server`.
- **Only classes the profile allows,** as with JVM arguments: `allowed_calls = ["com.example.mymod"]`. Without the entry the tool is off. An agent can't change it. The class that declares the method counts, so a mod's class can't be used to reach `Runtime.exec` or Minecraft itself.
- Like commands, it works only in the copied test world, never on a multiplayer server.
- The method runs on the chosen thread with a time limit. A method that never returns freezes the game, and `mc_status` says so.
- A called method can do whatever the mod can do, also with files. The list limits which code runs, not what that code does.

### Testing with KubeJS

KubeJS needs no tool of its own. It must be in the mod project's dev client. The agent changes the scripts with its own file tools, then:

| Script | How the change is loaded |
|---|---|
| Server scripts, such as recipes | `mc_command` with `reload` |
| Client scripts, such as tooltips | `mc_command` with `kubejs reload client_scripts` (1.20.1) or `kubejs reload client-scripts` (1.21.1) |
| Startup scripts, such as new items | `mc_stop`, then `mc_start`; `without_gradle` is enough |

After that it looks for script errors and checks the result in the game. A script used only for tests can also add a command that sets up a special case.

Errors are in `logs/kubejs/startup.log`, `server.log` and `client.log` in the run folder, and in `latest.log`, where they begin with `[KubeJS Server/]: file.js#line`. So the next tool result lists them as `new_errors`, and the chat says how many there are. Checked on 1.20.1 and 1.21.1 in [step 6](results/step-6.md#kubejs).

## How a session works

### Profiles

A profile tells the server how to start one project. It's a TOML file in `~/.cake-minecraft-mcp/profiles/`, outside every repo because it contains local paths. The bridge repo ships only examples.

```toml
name = "cakeprobe-1.20.4"
project = "<path to the mod project>"
gradle = ["gradlew.bat", "-Pcake.versions=1.20.4", "--console=plain"]
task = ":1.20.4:fabric:runClient"
mc_version = "1.20.4"
loader = "fabric"
names = "mojang"
gradle_java = "<JDK that runs Gradle>"
run_dir = "1.20.4/fabric/run"
world = "<optional template world for this version>"
allowed_jvm_args = ["-Dcakeprobe."]
allowed_calls = ["com.example.mymod"]  # for mc_call
start_timeout_s = 900
quiet_start = true     # new windows open behind the author's and don't take the focus
ignore_input = false   # true: only the bridge's clicks count, not the real mouse and keyboard
allow_other_worlds = false  # true: commands and clicks also work in the author's own worlds
allow_mods = false     # true: an agent may add mods from Modrinth for one start
```

An agent can only start commands from a profile. It can't pass its own command.

### Starting

1. Create a private session folder with a random 256-bit token.
2. Reserve one of the PC's client slots, two by default. Both existing slot systems (the Cake smoke runner and `mc-dev-client-test`) must see it, so the limit of two clients still holds.
3. Prepare the run folder: skip the first-launch screens and turn off "pause on lost focus", as the Cake smoke runner already does in part. If a world was requested, copy the template to `saves/cake-minecraft-mcp`.
4. Run the profile's task with a small Gradle **init script**, a file given on the command line and not stored in the project. It adds the agent and the session folder's path to that one run task.
5. The agent waits until Minecraft's main class is loaded, chooses a free port and writes `game.json` in the session folder: port, process ID, process start time, versions.
6. The server connects, checks the protocol version, and waits for the title screen or the world.

Loom 1.19.3 (Fabric) and ModDevGradle 2.0.151 (NeoForge) both build their run task on Gradle's `JavaExec`, which the init script needs. So do ForgeGradle 7 and ModDevGradle's variant for old Forge (1.20.1), and RetroFuturaGradle (1.12.2). ModDevGradle adds arguments at the last moment, so the init script hands over its own through Gradle's argument providers, which come after those. A project whose run task is different gets a clear error.

The token stays out of the command line, where other programs could read it. Only the folder path is passed.

**Without Gradle.** When a game that Gradle started ends normally, the launcher keeps the parts of its Java command in `~/.cake-minecraft-mcp/commands/<profile>.json`. `without_gradle` starts the game again from that. Nothing is compiled, so it's for scripts, data packs and more copies. If something the command needs is gone, or the profile means another project or version now, the start is refused and says to start normally once.

### Mods for one start

The author agreed to this on 2026-12-30. `mods` of `mc_start` names mods on Modrinth. Results: [mods](results/mods.md).

1. **Look up.** Each named mod gets its newest build for the profile's Minecraft version and loader, a release before a beta. From there on, every *required* dependency is followed. A library gets the version a mod asks for, the newest if two ask, else its newest build. Naming a library itself overrules that.
2. **Download** into `~/.cake-minecraft-mcp/mods/`, checked against Modrinth's SHA-512. A kept file is checked again before each use.
3. **Add** them to the run folder's `mods` once the folder is reserved, so also in a `copy`. `cake-minecraft-mcp-mods.json` lists them. When the game has ended, those are removed whose content is still ours; after a killed server, the next start does it. A mod the author has there under the same ID or file name wins.
4. **Loader version.** With `allow_mods`, the server reads what all jars in the folder ask for, also jars inside jars, and takes the lowest version that exists and suits all.
   - Fabric: the init script replaces an older `fabric-loader` wherever Gradle resolves it.
   - NeoForge: its plugin patches the game with a version it gets before any dependency is resolved, so replacing the dependency would mix two versions. The init script changes the project's version *property* in memory instead: one with "neo" in its name and an older version of the same line. If the project then still asks for the old one, the build stops with `LOADER_TOO_OLD`.
   - Without Gradle the recorded class path decides, so a start with a too old loader is refused. A command recorded with the newer loader keeps it until the next normal start.
5. **Refused mods.** Fabric shows what's missing in a window and waits, which used to look like a slow start. The launcher finds the loader's message in the log and ends the start with `MODS_REFUSED`.

Forge before 1.20.6 and NeoForge on 1.20.1 give their mods other names inside than a dev client has, so `mods` is refused there. Fabric translates them while loading. CurseForge isn't supported: its service needs a key.

### Stopping

1. Ask the game to save and quit, for up to 20 seconds, or 60 if a world may be open. A game that doesn't answer may have one open. Once the game has accepted, it gets the same time again to close. If this version has no name for closing, the game keeps running and the author is asked to close it.
2. If it's still running, end that one process, but only if its ID **and** start time match `game.json`.
3. Wait for the Gradle run to end, or end only our own Gradle client, first gently. Then release the slot, and keep the logs and screenshots.

The same steps run when the MCP session ends. If the server itself is killed, the next `mc_start` reports the leftover game and asks for a decision; it doesn't end the game by itself.

## Several games at once

- Each game has its own id, token, port, session folder and run folder. Two games never share a run folder, so `mc_start` refuses a second game in the same one. For more games of one project, `copy` gives each a run folder of its own in `~/.cake-minecraft-mcp/copies/`: mods, settings and scripts are copied at the first use, worlds and logs are not.
- Inside one game, actions run one after another. Status, chat and log waits can run alongside them.
- Different games run fully in parallel.
- **The limit is two** unless the author starts the server with `--max-games`, up to 16. Above two, the bridge reserves both slots of the other two slot systems, so no other test starts a game meanwhile.

### The twelve-game test

The PC: 32 GB memory (about 12 GB free in normal use), 28 threads, graphics card with 8 GB, 1920×1080 screen.

- **Memory decides.** Each game gets a fixed small heap. Newer versions otherwise ask for up to a quarter of the PC's memory each and claim it at once.
- **No Gradle per game.** A Gradle build can take gigabytes by itself. The first start of a project goes through Gradle; the bridge records the exact Java command, and further copies start from that directly, each with its own run folder.
- **Small and calm windows:** 480×270 in a 4×3 grid, sound off, short view distance, low frame limit.
- **Step by step:** 2, 4, 8, then 12. Before each start the bridge checks free memory and stops adding games when too little is left, instead of freezing the PC.
- **What counts as handling it well (proposal):** all twelve finish their own test with the right result, no action reaches the wrong game, no crash, and the bridge answers a status request within 2 seconds.

## Connection between server and agent

- HTTP on `127.0.0.1` with JSON, using the web server included in the JDK.
- Every request needs the session token. Requests with an `Origin` header or an unexpected `Host` are refused, so web pages can't reach the bridge.
- One request does one thing and has a time limit. Waiting is done by the Python server asking again.
- Each reply has the protocol version. If the versions differ, the server stops and says which side to update.
- Everything that touches the game runs on the game's main thread. If it doesn't answer in 10 seconds, the result is `GAME_NOT_RESPONDING`.
- Errors have a fixed code and a sentence that says what to do: `NOT_IN_WORLD`, `NO_SUCH_WIDGET`, `SCREEN_CHANGED`, `GAME_NOT_RESPONDING`, `MULTIPLAYER_REFUSED`, `UNSUPPORTED_SCREEN`, `NOT_ON_THIS_VERSION`.

## Script or MCP?

The question is whether something has to stay running, not whether the work is heavy.

- **Script in skills-minecraft:** reads files, answers, ends. Typo and translation checks, mixin name checks, crash logs.
- **This MCP server:** controls a running game.
- **Another MCP server:** searching Minecraft's source, where a big index stays open.
- **Skill text:** knowledge and judgement, such as what counts as proof.

When unsure, start with a script. Any agent can run it without setup, and an MCP server can call it later.

## Safety

- **It can only be there on purpose.** Nothing loads unless Java was started with the agent and a session folder with a valid token.
- **Singleplayer only.** On a multiplayer connection every action except status and stop is refused. If the bridge can't tell, it also refuses. The menus work, but the screens that lead onto a server (server list, direct connection, adding a server) can only be closed. A mod's own way onto a server isn't recognised; there, only the status and stopping the game are left. Each click and text of `mc_play` is checked by itself, because the one before may have opened such a screen.
- **Worlds.** It replaces or deletes only the world copy it made, which carries a marker file. Without the marker it stops. Commands are allowed in the copy, also if the template has cheats off. Commands, keys and clicks are refused in any other world and on the screens that list, edit or create worlds or ask about one (`OTHER_WORLD`). Only the profile can lift that, with `allow_other_worlds = true`. Looking, closing a screen and stopping always work.
- **Java calls** reach only classes that the profile lists.
- **Mods from Modrinth** only if the profile says `allow_mods = true`; an agent can't change that. A mod can do whatever the author's own programs can.
- **JVM arguments** must begin like an entry of the profile. Four are always refused, because Java would run a command or read more arguments from a file: `OnError`, `OnOutOfMemoryError`, `Flags` and `VMOptionsFile`.
- **The mouse stays free (proposal).** While the bridge is on, the game doesn't capture the mouse. A profile can turn that back on for playing by hand.
- A mod's own code still runs with the author's normal permissions. The bridge isn't a sandbox.

## macOS and Linux

Windows comes first. macOS and Linux are planned for later, so the code leaves room for them:

- **Agent:** one jar for every system. It has no Windows-only code.
- **Launcher:** everything that depends on the system sits in `server/src/cake_minecraft_mcp/system/`. A new system needs one new module there, with the functions listed in its `__init__.py`. Until then the launcher stops with `SYSTEM_NOT_SUPPORTED`.

To check when we port:

| System | Question |
|---|---|
| macOS | On high-resolution screens a picture has more pixels than the window. Clicks use window units, so the probe's size check has to allow a scale |
| macOS | GLFW needs `-XstartOnFirstThread`. The project's own run task should set it already |
| Linux | Do clicks and window sizes behave the same on X11 and Wayland? |
| Linux | Without a screen, for example on a build server, the game needs a virtual one such as Xvfb |

## Code layout

```
agent/
  core/        web server, session, JSON
  input/       lwjgl2, glfw, sdl
  game/        shared logic and variants
  names/       names files by version range
server/        Python package cake_minecraft_mcp: MCP tools, profiles, launcher, log reader
protocol/      example requests and replies, tested by both sides
testbeds/      smallest possible mod project per supported version and loader; two have KubeJS, one a mod for `mc_use` and `mc_call`
tools/         names check, one full session in the real game, many games at once, and a show of them on video
docs/
```

- The agent is compiled for Java 8 with a current JDK. JDK 25 still allows this but warns that it will be removed later, so the build pins its JDK.
- The agent carries its own copy of what it needs, under its own package name, so it can't clash with the game's or a mod's libraries. Expected: ASM for the input hooks, and a very small JSON reader.
- Python 3.11 or later, official MCP SDK version 2 (`MCPServer`). The rest uses the standard library.
- Licence Apache-2.0.
- No built jars in the repo. CI can publish the agent as a release file once the author decides to publish.

## Testing

| Level | What it covers | When |
|---|---|---|
| Java unit tests | Token, `Origin`/`Host` refusal, JSON, choosing names and variants; on Java 8, 17, 21 and 25 | Every change |
| Python unit tests | Profiles, paths with spaces, log positions, time limits, stopping, slots; against a fake game | Every change |
| Shared examples | Both sides read the same files in `protocol/` | Every change |
| Names check | Every release from 1.12, without starting the game | Every change to names |
| In game | One full session with every tool: `tools/full_session.py` | Each supported version before a release |
| In many games | Up to sixteen at once, each with a test of its own: `tools/many_games.py` | After changes to the launcher or to what several games share |

Checks that must **fail** correctly: wrong token, agent without a session, missing name, a click after the screen changed, a multiplayer connection, a frozen game, a crash during a call.

## Order of work

Each step ends with something that can be checked.

1. **Prove the agent at both ends and in the middle:** Forge 1.12.2, Fabric 1.20.4 and Fabric 26.4.1. On each: it loads through the init script, answers `mc_status`, delivers one click and takes one screenshot. Then two of them at the same time. **Stop here and decide again** if a version fails.
2. **Start and stop** reliably, including a crash, a freeze and a killed server.
3. **All ten tools on Fabric 1.20.4.** Done: [step 3](results/step-3.md).
4. **Compare with today's method.** Do three real Cake checks both ways and record the time and number of game starts. **(proposal)** Continue only if the bridge needs fewer starts and finds the same problems.
5. **`mc_use` and `mc_call` on Fabric 1.20.4,** see [above](#acting-in-the-world-and-in-a-mod).
6. **Names check, then the other four first versions.** 1.20.1 and 1.21.1 come first: KubeJS and most of the author's other projects use them. One real KubeJS check on each: change a recipe, reload, see it in the game.
7. **Skill in skills-minecraft.** Setup, when to use it, version check, what to do without it, and a short KubeJS test guide. Change the MCP line in `SCOPE.md`: the skill goes in Lite, the code stays here.
8. **The twelve-game test,** including direct starts without Gradle.
9. **More versions,** and Yarn names.

## Known risks

| Risk | What we do |
|---|---|
| Java's module system blocks access to Minecraft on Forge and NeoForge from 1.17 | It doesn't on Forge 1.20.1 and NeoForge 1.21.1 ([step 2](results/step-2.md)). A mod or library with its own `module-info` could still block private members; not tested |
| 1.12.2 build tools are old and need a full JDK 8 | Install a JDK 8 for that test project, after asking the author. This PC has only the Java 8 runtime |
| SDL and Vulkan are new and still changing | Use the game's own functions where possible; 26.4.1 is in step 1 |
| A name exists but does something different in another version | That's why a names check alone only gives "unverified" |
| Twelve games use up the PC's memory | Start step by step and stop early; the author chooses the moment, because other work suffers |
| Slow growth of variants | If one feature needs a variant for nearly every version, find another way or drop it |

## Left to the builder

- Exact JSON fields, names-file format and Java class names.
- How each input library is hooked, as long as the behaviour above holds.
- How many error lines and widgets fit in one result.

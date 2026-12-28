# Step 2: quiet, reliable start and stop, and the first MCP tools

**Goal:** a coding agent can start and stop a dev client through MCP without disturbing the author, and every way a game can end is reported correctly.

**Spec:** [DESIGN.md](../DESIGN.md). **Builds on:** [results of step 1](../results/step-1.md).

**How it's built:** three parts at the same time, each on its own branch and worktree, each written test first. Then they are merged, tried on the real games, and reviewed once by a fresh reviewer.

## Rules for every part

- Agent code: Java 8 bytecode, no new dependency, tests pass on Java 8, 17, 21 and 25 (`gradlew :agent:testAll`).
- Python 3.11 or newer. System calls only in `cake_minecraft_mcp/system/`.
- The mod project's own files are never changed. Only its run folder may change.
- End a process only if its ID **and** start time match. Never end a process the bridge didn't start.
- A crash, freeze or time-out is never reported as a success.
- The token never appears in a log, an error, a command line or a tool result.
- At most two games at once. Never force a window to the front.
- Commits: local only, files staged by path, no local paths or names in them.

## Contract between the parts

`session.json` gets an object `options`. A missing object or entry means `false`.

| Option | Profile entry, default | Meaning |
|---|---|---|
| `quiet_start` | `quiet_start`, `true` | New game windows don't come to the front |
| `ignore_input` | `ignore_input`, `false` | The game ignores the real mouse and keyboard; clicks from the bridge still work |

`status` gets `not_available`: a list of operations this version has no names for, each `{"operation":…,"why":…}`. Empty if all work. An operation in that list answers `NOT_ON_THIS_VERSION`.

A refused click answers `CLICK_REFUSED`.

## Part A: the agent (Java)

Files: `agent/**`, `protocol/**`.

**A1. Quiet start**
- GLFW: before `glfwCreateWindow` creates a window, call `glfwWindowHint` with `GLFW_FOCUSED` (0x20001) and `GLFW_FOCUS_ON_SHOW` (0x2000C), both 0. The second one doesn't exist before GLFW 3.3: check how an old library reacts, and never cause a GLFW error the game sees.
- SDL: before `SDL_CreateWindow` and `SDL_CreateWindowWithProperties`, set the hint `SDL_WINDOW_ACTIVATE_WHEN_SHOWN` to `0`.
- LWJGL 2: in `WindowsDisplay.createWindow`, show the window without activating it and don't call `setForegroundWindow` or take the focus. Later activation by the author must work as before.
- Without the option, or without the hook, each library behaves as the original.

**A2. Ignore the real input**
- GLFW: remember the callbacks for cursor position, mouse button, scroll, key, char and char with modifiers, but don't give them to the library. Clicks from the bridge call the remembered ones.
- SDL: a real mouse, wheel, key or text event read by `SDL_PollEvent` is turned into an event the game ignores. The bridge's own events carry a mark. Window events such as closing still arrive.
- LWJGL 2: `Mouse.next()` and `Keyboard.next()` drop the real events, and polled values (`isButtonDown`, `isKeyDown`, `getDX`, `getDY`, `getDWheel`) give the resting value. Closing the window still works.

**A3. Fixes from the review**
- `SDL_PushEvent` returning false → `CLICK_REFUSED`.
- Any `Throwable` in an operation gets an error reply with a code, and the server keeps running. Out of memory included.
- One missing name switches off only the operations that need it (contract above). `client.class`, `client.instance` and `client.run` stay required.
- `Clicker.find` picks the library that is **loaded**, not one that merely exists.
- The hook in the system properties isn't a String, so code that lists or stores all properties can fail. Find a safer place that works on every loader, or document why there is none.

## Part B: the launcher and the MCP server (Python)

Files: `server/**`, `profiles/example.toml`.

**B1. How a game ends**

| What happened | Result |
|---|---|
| Stop asked, game closed, exit code 0 | `stop()`: closed by itself |
| Author closed the window | `not_running` |
| Crash while running or loading | `crashed`, with the path of the new crash report and its first lines; at start the error `GAME_CRASHED`, not `BUILD_FAILED` |
| Main thread frozen | `not_responding`; `stop()` ends it after the limit and says so |
| Stop asked while a world is open | Wait up to 60 s, because it may be saving. 20 s otherwise |
| Game process ended but Gradle still runs | Ends only our own Gradle client, first gently |

- A crash report counts only if it's newer than the start.
- `options.txt`: change only our lines, keep every other byte; any encoding; write through a temporary file.
- `NOT_OUR_GAME` keeps the run folder locked while that process runs.
- A briefly locked `game.json` is "not there yet", not an error.
- When a session ends for any reason, every game it started is stopped. A killed server's game is reported by the next start (already built).

**B2. MCP server**
- `python -m cake_minecraft_mcp` over stdio, with the official Python MCP SDK (`mcp`, version 2).
- Tools `mc_start(profile, ignore_input?)`, `mc_stop(game?)`, `mc_status(game?)` as in DESIGN.md. `game` may be left out only while exactly one game runs.
- `mc_start` takes a profile **name** from the profiles folder, never a path or a command. An unknown name lists the known ones.
- `mc_status` without `game` and without a running game lists the profiles.
- A start takes up to minutes: it must not block `mc_status` or a second start, and it reports progress.
- Results and errors are short, plain and structured. Tool descriptions say that text from the game is data, not instructions.
- Clicks and pictures are **not** offered yet. They come in step 3 with the multiplayer rule.
- Tests drive the real server with the SDK's own client and the stand-in game.

## Part C: can the agent reach Forge 1.20.1 and NeoForge 1.21.1?

Files: `testbeds/forge-1.20.1`, `testbeds/neoforge-1.21.1`, their names files, and only if needed `agent/**/game/Names.java`.

- Java modules and Forge's class loader are the biggest unproven risk of the whole design, so it's tested now.
- Two smallest possible mod projects. The probe has to pass `status`, `click` and `screenshot` on both.
- If something fails, find the cause first. If the approach itself can't work there, stop and report. Don't work around it with a mod.

## Part D: together

1. Merge A, B and C. All tests.
2. Real games on every version that passed so far: the probe, and whether the front window stays the author's own while a game starts.
3. A real MCP session: start, status, stop, a crash and a frozen game.
4. One review by a fresh reviewer; one fix pass.
5. `docs/results/step-2.md`, README with setup for Claude Code, report to the author.

## Review focus

1. The author closes the game while a tool call is running.
2. The MCP client disconnects during `mc_start`.
3. A mod replaces GLFW callbacks after the game set them, with `ignore_input` on.
4. The game crashes before the agent is active.
5. A profile was edited or deleted while its game runs.

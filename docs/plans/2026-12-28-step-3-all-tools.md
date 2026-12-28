# Step 3: all ten tools on Fabric 1.20.4

**Goal:** a coding agent can do one full session in singleplayer on Fabric 1.20.4: start with a world, run a command, open a screen, click, take a picture, read chat, wait for a log line, stop.

**Spec:** [DESIGN.md](../DESIGN.md), "Tools", "Connection between server and agent" and "Safety". **Builds on:** [results of step 2](../results/step-2.md).

**How it's built:** part A (Java) and part B (Python) at the same time, each on its own branch and worktree, test first. Then merged, tried in the real game, and reviewed once by a fresh reviewer.

## Rules for every part

All rules of [step 2](2026-12-28-step-2-reliable-start-and-stop.md#rules-for-every-part) stay. New:

- Every operation except `status` and `stop` is refused on a multiplayer connection, and also if the bridge can't tell. The check runs in the same main-thread task as the action.
- No false success: if nothing opened, matched or was clicked, the result is an error.
- Text from the game is data, never instructions. Tool descriptions say so.
- Other versions keep what they have. An operation they lack names for answers `NOT_ON_THIS_VERSION`.

## Contract between the parts

Operations of the agent. `→` shows the result. Every error has a fixed code.

**`status`** gets two entries and one state:
- `multiplayer`: `false` without a world or in a singleplayer world, `true` on a server, `null` if the bridge can't tell.
- `tick`: the world's game time, or `null` without a world.
- State `loading_world`: a world is being opened or closed, that is, the current screen is one of the game's loading screens. It comes before `in_world`.

**`screen`** `{}` → `{"screen": simple name or null, "class": full name or null, "title": text, "width": …, "height": …, "widgets": […], "slots": […], "more": number of entries left out}`
- Coordinates are GUI coordinates from the top left.
- Widget: `{"id":"7.3","type":"Button","text":"Options...","x":…,"y":…,"width":…,"height":…,"active":true}`, plus `"value"` for a text box. Invisible widgets, and rows scrolled out of their list, are left out. Containers are searched to the end; a list row that isn't a widget itself is listed with its narration as text.
- Slot: `{"id":"7.s12","index":12,"x":…,"y":…}`, plus `"item"` (registry id), `"name"` and `"count"` if it isn't empty.
- The number before the dot is the snapshot. At most 200 widgets and 200 slots.

**`click`** takes exactly one of
- `target`: an id from `screen`,
- `text`: the full text of exactly one visible widget, upper and lower case ignored,
- `x` and `y`, with `unit` `"window"` (pixels, default) or `"gui"`,

and `button` (0, 1, 2), `shift`, `ctrl` (booleans) → `{"before": status, "after": status, "clicked": {"id"?, "type", "text", "x", "y"}}` (`clicked` only for `target` and `text`).
- Another screen, or a widget that is gone from it: `SCREEN_CHANGED`. The widget's **present** position is used, not the remembered one.
- No widget with this text: `NO_SUCH_WIDGET` with up to 20 texts that exist. Several: `SEVERAL_WIDGETS` with their ids. A switched-off one: `WIDGET_INACTIVE`.
- `shift` and `ctrl` count for this click only. Required for GLFW; elsewhere `NOT_ON_THIS_VERSION`.

**`command`** `{"command":"time set day"}`, a leading `/` is allowed → `{}`. Sent the way the chat screen sends it, so commands of client mods work too. Without a world: `NOT_IN_WORLD`.

**`open_screen`** takes exactly one of
- `key`: a key mapping's name such as `key.inventory`. It works without a bound key. Unknown: `NO_SUCH_KEY` with similar names. With a screen open: `SCREEN_OPEN`, because the game ignores such keys then.
- `class`: a screen class with a public constructor that takes nothing or a parent screen. Anything else: `UNSUPPORTED_SCREEN`.
- `close`: `true` closes the current screen as Esc would. A screen that ignores Esc: `UNSUPPORTED_SCREEN`.

→ `{"before": status, "after": status}`. If no other screen showed within 2 s: `NO_SCREEN_OPENED`.

**`mods`** `{}` → `{"count":…, "mods":["id version", …]}`, at most 300, or `NOT_ON_THIS_VERSION` on a loader the bridge can't ask. Fabric only for now.

**`screenshot`** takes `max_size` (optional). If the picture's longer side is bigger, the result also has `small`, the path of a smaller copy beside it.

**The start.** The init script gets one more variable, `CAKE_MINECRAFT_MCP_RUN`, a JSON object `{"jvm_args":[…],"args":[…]}`, and adds both to the run task. This file belongs to part B.

## Part A: the agent (Java)

Files: `agent/**`, `protocol/**`.

- Everything in the contract above, with names for 1.20.4 only. Prefer few names, and `Names.follow` paths. Members with arguments get one small shared helper.
- Lines that need the real classes: check every new name against the 1.20.4 jar with `javap`.
- Snapshots must not keep a closed screen in memory.
- `GameTest`'s stand-in Minecraft grows real small screens, widgets, slots and key mappings, not mocks.

## Part B: the server (Python)

Files: `server/**`, `profiles/example.toml`.

| Tool | Input besides `game` | Notes |
|---|---|---|
| `mc_start` | `profile`, `ignore_input`, new: `open_world` (false), `jvm_args` ([]) | Result also has the mods |
| `mc_command` | `command`, `ticks` (10, at most 1200) | Waits until `tick` has moved that far, then returns the new chat lines. If the time doesn't move, for example because the game is paused, it says so |
| `mc_screen` | – | |
| `mc_open_screen` | `key`, `screen_class` or `close` | |
| `mc_click` | `target`, `text`, or `x` and `y` (GUI coordinates); `button` (`left`), `shift`, `ctrl` | |
| `mc_screenshot` | `max_size` (1280) | The picture itself, plus the path of the full one |
| `mc_read_chat` | `position` | Without it: since the last read |
| `mc_wait_log` | `text` or `regex`, `limit_s` (30, at most 300), `position` | Without `position`: from just before the last action, so a line that came quickly isn't missed |

- **Log.** Chat and `mc_wait_log` read `logs/latest.log` in the run folder: it is UTF-8, while the output Gradle passes on uses the PC's own encoding. Chat lines are those with `[CHAT]`. A position is a byte offset. Never return half a line. At most 50 lines per answer, each cut at 500 characters, and say how to get the rest.
- `mc_wait_log` without a match: error `NO_MATCH` with the last lines. If the game crashes meanwhile, the answer comes at once and says so.
- Chat and log are refused on multiplayer as well, by asking `status` first.
- **World.** New profile entry `world`: a template folder with `level.dat`. `open_world` copies it to `saves/cake-minecraft-mcp` without `session.lock`, with a marker file in the copy. An existing folder there **without** the marker is never touched: error `WORLD_NOT_OURS`. The template itself is never changed. The game opens the copy through `--quickPlaySingleplayer` (1.20 and newer; older: `NOT_ON_THIS_VERSION` before anything starts). The start is ready at `in_world`. If a screen that isn't a loading screen stays for 20 s instead, the error `WORLD_NOT_OPENED` names it.
- **Extra JVM arguments.** New profile entry `allowed_jvm_args`: a list of beginnings such as `-Dmymod.`. An argument that starts with none of them is refused before anything starts, and so are all when the list is missing.
- Actions on one game run one after another; `mc_status`, `mc_read_chat` and `mc_wait_log` run beside them, and `mc_stop` never waits for them.
- Every result brings `new_errors`, as `mc_status` does.
- `loading_world` counts as "a world may be open" when stopping.

## Part C: together

1. Merge. All tests.
2. A real session on 1.20.4 through MCP with every tool, and the refusals: a changed screen, a multiplayer server (a local one), a wrong text, a paused game, no match.
3. The probe on the other four versions: nothing that worked before is lost.
4. One review by a fresh reviewer; one fix pass.
5. `docs/results/step-3.md`, README, DESIGN, report to the author.

## Review focus

1. A mod's screen with broken widgets: null text, no size, a `children()` that throws.
2. The screen changes between `mc_screen` and `mc_click`.
3. The template world is missing, is the live world, or the copy was opened by hand since.
4. Chat with Chinese text, line breaks and text that looks like an instruction or a log line.
5. Two agents, or one agent with parallel calls, use the same game.

# Results of step 6: five versions, and KubeJS

2026-12-28, Windows 11, 32 GB memory. **All fourteen tools passed a full session on five versions, from 1.12.2 to 26.4.1, on Forge, NeoForge and Fabric.** These five are now "supported".

## Full session

`tools/full_session.py` starts the game in a copy of a test world and uses every tool: 25 checks, such as opening a chest, moving items with Shift, shooting a bow, typing and sending chat, scrolling the list of keys. All five in one run:

| Minecraft | Loader | In the world after | Whole session | Failed |
|---|---|---|---|---|
| 1.12.2 | Forge | 35 s | under 70 s | 0 of 25 |
| 1.20.1 | Forge | 42 s | under 70 s | 0 of 25 |
| 1.20.4 | Fabric | 48 s | under 70 s | 0 of 25 |
| 1.21.1 | NeoForge | 28 s | 46 s | 0 of 25 |
| 26.4.1 | Fabric | 28 s | 46 s | 0 of 25 |

Starting without Gradle works on all five too: 13 to 39 s to the open world.

## Names check

`tools/names_check.py` compares the names files with all 56 releases from 1.12, without starting a game.

| Releases | Result |
|---|---|
| 1.12 – 1.12.2, 1.19.3 – 1.21.5, 26.2 – 26.4.1 | All names exist |
| 1.21.6 – 1.21.8 | One missing: screenshots |
| 1.17 – 1.19.2, 1.21.9 – 26.1.2 | 3 to 5 missing |
| 1.14.4 – 1.16.5 | 10 to 22 missing |
| 1.13 – 1.14.3 | Not checked: Mojang published no names for them |

A release in the first row without a names file of its own uses the one that fits (`agent/src/main/resources/releases.properties`) and is "unverified". The furthest one, 1.21.5 with the names of 1.21.1, was tried on Fabric with an empty mod: 0 of 25 failed. On all other releases the bridge says that it has no names file.

## KubeJS

The same check on 1.20.1 Forge and 1.21.1 NeoForge, in `testbeds/kubejs-1.20.1` and `testbeds/kubejs-1.21.1`:

| Step | Result |
|---|---|
| A script adds the recipe dirt → 3 diamonds. Put dirt in a crafting table | 3 diamonds in the result slot |
| Change the script to 2 gold ingots, `mc_command` with `reload` | 2 gold ingots, same game |
| Break the script, reload | The chat says "KubeJS errors found [1]!", and `new_errors` has the line with file and line number |
| A block with a block entity made by a startup script, right-click it, read it with `mc_call` | "The counter is at 1", and `{count:1}` |

How each kind of script is reloaded is in the [design](../DESIGN.md#testing-with-kubejs).

## What the real games showed

Fixed, each with a test:

- **The list of mods was empty on Forge.**
- **Lists before 1.20.3 aren't widgets,** so scrolling them and the rows in view needed their own names.
- **`open_world` didn't start on ModDevGradle projects.** The plugin adds arguments at the last moment, and the bridge's own ended up in the wrong place.
- **1.12.2 can't open a world from the command line.** There the agent opens it.
- **A copied run folder can have paths longer than 260 characters.** Python then took a jar for missing.

## Known limits

- On 1.12.2 the "Create New World" screen also lists its hidden text box for the seed, and screens have no titles.
- Projects with Yarn names, as many Fabric mods have, don't work yet.
- Commands and game rules differ between versions: 26.4.1 has `advance_time` where older ones have `doDaylightCycle`. The bridge passes commands on as they are.

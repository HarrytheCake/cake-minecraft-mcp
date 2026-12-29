# Results of step 6: five versions, and KubeJS

2026-12-28, Windows 11, 32 GB memory. **All fourteen tools passed a full session on five versions, from 1.12.2 to 26.4.1, on Forge, NeoForge and Fabric.** These five are now "supported".

## Full session

`tools/full_session.py` starts the game in a copy of a test world and uses every tool: 27 checks, such as opening a chest, moving items with Shift, shooting a bow, walking, typing and sending chat, scrolling the list of keys, and asking the loader for its mods with `mc_call`. All five in one run, after the fixes of the review:

| Minecraft | Loader | In the world after | Whole session | Failed |
|---|---|---|---|---|
| 1.12.2 | Forge | 37 s | 61 s | 0 of 27 |
| 1.20.1 | Forge | 43 s | 68 s | 0 of 27 |
| 1.20.4 | Fabric | 54 s | 80 s | 0 of 27 |
| 1.21.1 | NeoForge | 36 s | 62 s | 0 of 27 |
| 26.4.1 | Fabric | 34 s | 110 s | 0 of 27 |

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

A release in the first row without a names file of its own uses the one that fits (`agent/src/main/resources/releases.properties`) and is "unverified". The furthest one, 1.21.5 with the names of 1.21.1, was tried on Fabric with an empty mod: 0 of 27 failed. On all other releases the bridge says that it has no names file.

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

## What the review found

Two fresh reviewers read steps 5 and 6 and the start without Gradle. Fixed, each with a test that failed first:

- **On 1.12.2, a second call behind a slow one froze the whole client.** There, handing work to the game waits until the task before it is done. The bridge now does that on a thread of its own.
- **Screens onto a server were missing from the lists:** all of Realms, a server's code of conduct on 26.x, and the friends list of the author's account there. The lists can now name whole packages, and the names check reports a screen of these kinds that no list has.
- **`allowed_calls` had a gap.** A method of an allowed class could lead to an override in a class that isn't allowed.
- **`without_gradle` and `copy` didn't notice that a profile means another project or version now.** The old build would have run under the new name. Both are refused now.
- **An extra `-Xmx` for one start took the project's own out of the recorded command.**
- **With `--max-games` above two, a killed server's slots came free** while some of its games still ran.
- **The first version of the full session proved too little:** no successful `mc_call`, and three checks that could pass by accident.
- Smaller ones:
  - Shift is let go also when a click is prepared too late, and the click isn't sent.
  - A result that can't be read no longer hides that the call worked.
  - `open_world` checks again just before it opens the world.
  - A copy has folders such as `config/backups`. Only `logs`, `saves` and the like at the top are left out.
  - A start can be cancelled while its run folder is copied.

Not changed: `mc_stop` can't cancel a start before the game has an id, that is while a world or run folder is copied. Cancelling the call itself works.

## Known limits

- **On 26.4.1 the game sometimes stops for one to five seconds.** Thread dumps show Minecraft's Vulkan renderer waiting for the graphics card. The same session took 46 s at a quiet moment and up to 148 s at others, also with the bridge from before the review. Nothing failed because of it except a check that counted ticks exactly.
- On 1.12.2 the "Create New World" screen also lists its hidden text box for the seed, and screens have no titles.
- Projects with Yarn names, as many Fabric mods have, didn't work yet. They do since [step 9](step-9.md).
- Commands and game rules differ between versions: 26.4.1 has `advance_time` where older ones have `doDaylightCycle`. The bridge passes commands on as they are.

# Results of step 9: more versions, and Yarn's names

2026-12-29, Windows 11, 32 GB memory.

## Names

`tools/names_check.py` compares the names files with every release, without starting a game.

| Releases | Mojang's names | Yarn's names |
|---|---|---|
| 1.16 – 1.21.11 | All names exist in each of the 35 releases | The same |
| 26.1 – 26.4.1 | All names exist | None: Yarn ends with 1.21.11, and Minecraft ships with Mojang's names since |
| 1.12 – 1.12.2 | MCP names, as before | – |
| 1.13 – 1.14.3 | Not checked: Mojang published no names for them | Not looked at |
| 1.14.4 – 1.15.2 | 7 to 12 missing, so there is no names file | Not looked at |

Before this step it was 1.12 – 1.12.2, 1.19.3 – 1.21.5 and 26.2 – 26.4.1.

## In the real game

`tools/full_session.py`, 28 checks with every tool, on Fabric. These fifteen passed without a failure, and `mc_status` calls them "supported":

| Minecraft | Names | Ready after |
|---|---|---|
| 1.16.5 | Mojang | 45 s |
| 1.16.5 | Yarn | 35 s |
| 1.17.1 | Mojang | 28 s |
| 1.18.2 | Mojang | 36 s |
| 1.19 | Mojang | 71 s |
| 1.19.2 | Mojang | 70 s |
| 1.19.4 | Mojang | 40 s |
| 1.20.1 | Yarn | 47 s |
| 1.20.4 | Yarn | 48 s |
| 1.21.1 | Yarn | 50 s |
| 1.21.8 | Mojang | 41 s |
| 1.21.10 | Mojang | 39 s |
| 1.21.11 | Mojang | 48 s |
| 1.21.11 | Yarn | 21 s |
| 26.1.2 | Mojang | 22 s |

The five versions from before passed again with the changed agent: 1.12.2 and 1.20.1 on Forge, 1.20.4 and 26.4.1 on Fabric, 1.21.1 on NeoForge.

## What differs between the versions

Most of it is only another name. Four things needed code in the agent, each with a test that failed first:

- **Commands.** Until 1.18.2 they go through the chat with a `/`, on 1.19 through the player. On 1.19.1 and 1.19.2 there are two ways. The shorter one refuses every command with a message in it, such as `say`, and only its result tells. The bridge uses the other one.
- **Opening a world.** The game can only start with a world since 1.20. Before that the agent opens the bridge's copy from the title screen, as it already did on 1.12. The call takes other arguments on nearly every version, so the names file says which.
- **What an item is called.** Before 1.18.2 only the game's list of items knows that.
- **Rows of a list.** On 1.16 they can't say what is on them, so `mc_screen` shows them without a text.

## Yarn

`tools/yarn_names.py` writes the Yarn files from those with Mojang's names. Both sets name the same members of the obfuscated game, so each step of a path is looked up there. The names check then reads the result against the game with Yarn's names, as it does with any other file.

- **Not every release can share a file.** Yarn renames more between releases than Mojang does. Nine releases that share a file with Mojang's names got one of their own for Yarn.
- **The check found a gap.** With the shared file, 1.20.2 would have had a server screen that the bridge doesn't refuse. The check now knows the screens to refuse by their Yarn names too. Realms and the multiplayer screens are listed as whole packages, so a renamed one there is refused too. If any other screen on the list is missing in the running game, because of another build of Yarn or a wrong profile, the bridge changes nothing at all and says which one.
- **The names come from the newest build of Yarn.** With an older one, a tool whose name differs shows up in `not_available`.
- If the profile says `mojang` and the project uses Yarn, or the other way round, the start fails at once and says what to change.

## Known limits

- **The template world must fit the version.** For a world from a much older version the game asks about a backup first (seen on 26.1.2 with a world from 1.21.1). The bridge leaves that question to the author, and the start fails with `WORLD_NOT_OPENED`. Worlds from 1.12.2 opened without a question on 1.16.5 to 1.19.4, and one from 1.21.1 on 1.21.8 to 1.21.11.
- The new versions ran on Fabric only. Forge from 1.17 and NeoForge use the same names, but there the bridge says "unverified".
- **Forge 1.16 doesn't work,** with neither MCP names nor "official" ones: until 1.16.5 ForgeGradle takes only fields and methods from Mojang and keeps its own class names. The bridge then refuses to change anything. Tested with fake classes, not on a real Forge 1.16.

## What the review found

A fresh reviewer read this step before it was pushed. Fixed, the first two each with a test that failed first:

- **On Forge 1.16 the lists of screens to refuse fitted nothing,** so clicks by position could have gone to the list of servers, or to the author's worlds. The agent now looks for every screen on its lists before the first change, and refuses all changes if one is missing.
- **With Yarn's names on 1.21.9 to 1.21.11 the list of servers counted as a server,** so nothing but `mc_stop` got out of it again.
- The tests of these lists covered the five old versions only. Now they read every names file.
- `names_check.py` kept an old choice of screens for Yarn in its cache.
- An item that no mod registered was called `minecraft:air` on 1.16 to 1.18.1.

All sessions above ran after these fixes.

## Try it

`testbeds/fabric-any` starts any release from 1.16, with either set of names:

```
gradlew :runClient -Pmc=1.18.2
gradlew :runClient -Pmc=1.18.2 -Pyarn=1.18.2+build.4
```

It ran with a JDK 25 for Gradle, and needs the one of the Minecraft version: 8 for 1.16, 17 for 1.17 to 1.20.4, 21 up to 1.21.11. It downloads none by itself.

In a profile, put these arguments into `gradle`, and give each version a `run_dir` of its own, `run/<version>`, or `run/<version>-yarn`.

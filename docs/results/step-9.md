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

`tools/full_session.py`, 28 checks with every tool, on Fabric. These ten passed without a failure, and `mc_status` calls them "supported":

| Minecraft | Names | Ready after |
|---|---|---|
| 1.16.5 | Mojang | 53 s |
| 1.16.5 | Yarn | 37 s |
| 1.17.1 | Mojang | 60 s |
| 1.18.2 | Mojang | 55 s |
| 1.19 | Mojang | 68 s |
| 1.19.2 | Mojang | 72 s |
| 1.20.4 | Yarn | 34 s |
| 1.21.11 | Mojang | 53 s |
| 1.21.11 | Yarn | 52 s |
| 26.1.2 | Mojang | 32 s |

The two Yarn files of 1.16.5 and 1.21.11 got more screens to refuse after their session; the names check has read them since, the game hasn't.

**Not run yet,** because the PC had too little free memory: 1.19.4, 1.21.8 and 1.21.10 with Mojang's names, 1.20.1 and 1.21.1 with Yarn's. They stay "unverified".

Of the five versions from before, 1.20.4 passed again with the changed agent. 1.12.2, 1.20.1, 1.21.1 and 26.4.1 still have to.

## What differs between the versions

Most of it is only another name. Four things needed code in the agent, each with a test that failed first:

- **Commands.** Until 1.18.2 they go through the chat with a `/`, on 1.19 through the player. On 1.19.1 and 1.19.2 there are two ways. The shorter one refuses every command with a message in it, such as `say`, and only its result tells. The bridge uses the other one.
- **Opening a world.** The game can only start with a world since 1.20. Before that the agent opens the bridge's copy from the title screen, as it already did on 1.12. The call takes other arguments on nearly every version, so the names file says which.
- **What an item is called.** Before 1.18.2 only the game's list of items knows that.
- **Rows of a list.** On 1.16 they can't say what is on them, so `mc_screen` shows them without a text.

## Yarn

`tools/yarn_names.py` writes the Yarn files from those with Mojang's names. Both sets name the same members of the obfuscated game, so each step of a path is looked up there. The names check then reads the result against the game with Yarn's names, as it does with any other file.

- **Not every release can share a file.** Yarn renames more between releases than Mojang does. Nine releases that share a file with Mojang's names got one of their own for Yarn.
- **The check found a gap.** With the shared file, 1.20.2 would have had a server screen that the bridge doesn't refuse. The check now knows the screens to refuse by their Yarn names too. Realms and the multiplayer screens are listed as whole packages, so another build of Yarn can't open a gap by renaming one.
- **The names come from the newest build of Yarn.** With an older one, a tool whose name differs shows up in `not_available`.
- If the profile says `mojang` and the project uses Yarn, or the other way round, the start fails at once and says what to change.

## Known limits

- **The template world must fit the version.** For a world from a much older version the game asks about a backup first (seen on 26.1.2 with a world from 1.21.1). The bridge leaves that question to the author, and the start fails with `WORLD_NOT_OPENED`. Worlds from 1.12.2 opened without a question on 1.16.5 to 1.19.2, and one from 1.21.1 on 1.21.11.
- The new versions ran on Fabric only. Forge and NeoForge use the same names, but there the bridge says "unverified".
- MCP names on 1.16, which some Forge projects still have, don't work.

## Try it

`testbeds/fabric-any` starts any release from 1.16, with either set of names:

```
gradlew :runClient -Pmc=1.18.2
gradlew :runClient -Pmc=1.18.2 -Pyarn=1.18.2+build.4
```

In a profile, put these arguments into `gradle`, and give each version a `run_dir` of its own, `run/<version>`, or `run/<version>-yarn`.

# Progress

What is done, and what comes next. Whoever continues starts here, then reads the [design](DESIGN.md). Each part is updated and committed as soon as it's finished. A step is pushed after a fresh reviewer has read it and its findings are fixed.

| Step | State |
|---|---|
| 1 to 3 | Done and pushed. Results: [1](results/step-1.md), [2](results/step-2.md), [3](results/step-3.md) |
| World limit (after step 3) | Reviewed, findings fixed ([result](results/step-3.md#the-world-limit-second-review)), pushed |
| 4 Compare with today's method | Done, [result](results/step-4.md): go on. Reviewed, findings fixed, pushed |
| 5 `mc_use` and `mc_call` | Done, [result](results/step-5.md). Reviewed, findings fixed, pushed |
| 6 Names check, other four versions, KubeJS | Done, [result](results/step-6.md). Reviewed, findings fixed, pushed |
| 7 Skill in skills-minecraft | Done on the branch `feature/game-bridge` there: tried by two fresh agents, reviewed, findings fixed, pushed. Merged into its `main` on 2026-12-29 (pull requests 16 and 17) |
| 8 Twelve-game test | Done, [result](results/step-8.md): twelve games of 1.12.2 pass, and eight of the five versions. Reviewed, findings fixed, pushed |
| 9 More versions, and Yarn's names | Built, [result](results/step-9.md). The full session passed on ten more versions, and with Yarn's names on five. Reviewed, findings fixed, pushed |

## Step 4: compare with today's method

- [x] 4a Choose three real checks and write down what each must find
- [x] 4b Today's method: 4 starts, 158 lines of new test code
- [x] 4c The bridge: 3 starts, the same problems found
- [x] `mc_type` and `mc_scroll` on 1.20.4 (the agent part should fit 1.13 to 26.2), agent and server
- [x] 4d `results/step-4.md`, decide whether to go on
- [x] 4e Review, fixes, push

## Step 5: `mc_use` and `mc_call` on 1.20.4

- [x] 5a [Plan](plans/2026-12-28-step-5-use-and-call.md) with the exact contract
- [x] 5b `mc_use` in the agent
- [x] 5c `mc_call` in the agent, with the allow-list
- [x] 5d Both in the server
- [x] 5e Real session on 1.20.4 with the test mod in `testbeds/fabric-1.20.4`: every case of the plan gave the planned answer
- [x] 5f `results/step-5.md`, review, fixes, push (together with step 6)

## Step 6: other versions

- [x] 6a `tools/names_check.py` over all releases from 1.12: 1.19.3 to 1.21.5 fit fully, 1.17 to 1.21.8 almost. 1.20.1, 1.21.1 and 26.4.1 have the full set of names. 1.12.2 has them too, with its own way to read screens. Releases that fit fully now use the names file that fits (`releases.properties`); 1.21.5 passed a full session that way
- [x] 6b 1.20.1 Forge: real session with every tool and the KubeJS check pass (`testbeds/kubejs-1.20.1`). Found and fixed: names of mods, lists before 1.20.3, arguments ModDevGradle adds late
- [x] 6c 1.21.1 NeoForge: real session with every tool and the KubeJS check pass at the first try (`testbeds/kubejs-1.21.1`)
- [x] 6d 26.4.1 Fabric: real session with every tool passes, with typing, scrolling and Shift-click through SDL. Found and fixed: `after` of `mc_use` was read before the wait
- [x] 6e 1.12.2 Forge: names, real session with every tool passes. The agent opens the test world itself there
- [x] `tools/full_session.py`: one session with every tool, passed on all five versions in one run; they are now "supported"
- [x] 6f `results/step-6.md`, review, fixes, push. Two fresh reviewers read steps 5, 6 and 8a. Fixed, each with a test first:
  - Agent
    - [x] A1 1.12.2: handing over work waits for the task before it, so a second call behind a slow one freezes the client
    - [x] A2 Shift stays down if a click is prepared too late
    - [x] A3 Screens onto a server that no list has: Realms everywhere, code of conduct and dialogs on 26.x, `ServerReconfigScreen` on 1.20.2
    - [x] A4 Friends list on 26.x
    - [x] A5 `allowed_calls`: a compiler's bridge method leads to an override in a class that isn't allowed
    - [x] A6 The names check doesn't notice such missing screens
    - [x] A7 A result that can't be read hides that the call worked
    - [x] A8 `open_world` checks in one task and opens in another
  - Server
    - [x] B1 `--max-games`: slots of a killed server come free while its other games still run
    - [x] B2 `without_gradle` and `copy` don't notice that the profile now means another project or version
    - [x] B3 JVM arguments given for one start change the recorded command
    - [x] B4 `full_session.py` has no successful `mc_call`
    - [x] B5 Its checks of `mc_read_chat`, holding a key and the picture can pass by accident
    - [x] B6 A copy leaves out folders named `logs`, `backups` and so on at any depth
    - [x] B7 A start can't be cancelled while a run folder is copied
    - [x] B8 Two misleading messages

## Step 7: skill

- [x] 7a Skill text and KubeJS test guide, on a branch of skills-minecraft
- [x] 7b The repo's own checks, and tries by two fresh agents with a KubeJS task that didn't name the skill. With the bridge: found the skill, changed two scripts, proved both in the game (61 steps, 88 s), and noticed that sneaking with an item in the hand skips the block. Without the bridge: changed them and said that nothing was tested
- [x] 7c Fresh review: 7 important and 15 minor findings, checked in the game where needed (`/reload` ends only after `mc_command` returns; `kubejs reload textures` doesn't load a new texture). Pushed as `feature/game-bridge`, without a pull request. The review also found two starts that waited 15 minutes for nothing: a `task` without its full path is a profile error now, and a game with Yarn's names is reported at once

## Step 8: twelve games

- [x] 8a Direct start without Gradle, run folders of their own, more than two games (`--max-games`). Tried on 1.20.4 Fabric and 1.20.1 Forge
- [x] 8b Memory needed for each game (0.6 GB on 1.12.2, 1.0 to 1.4 GB on newer versions) and settings for small games, in `tools/many_games.py`
- [x] 8c 2, 4, 8, then 12 games, each with its own test. Twelve of 1.12.2 and eight of the five versions passed; of 1.20 and newer alone, six fit
- [x] 8d `results/step-8.md`, fresh review, fixes ([list](results/step-8.md#what-the-review-found)), push

## After step 8: the show

- [x] Memory counted by each game's size, and four games started at a time
- [x] `mc_play`: up to 200 steps, one a tick. Passed the full session on all five versions
- [x] `tools/show.py`: twelve games, each with something else to do, on video ([result](results/show.md))
- [x] `mc_play` with a clock: up to 500 steps, each with its own moment. Up to 16 games. Passed the full session on all five versions
- [x] The show with sixteen games that fill the screen, and with music at the end ([result](results/show.md#sixteen-games-and-music))
- [x] Fresh review; everything important is fixed, with a test except for two small checks of the show's input. The important one: several clicks and a text in one step of `mc_play` went to the game together, so on versions with GLFW (seen on 1.20.4) they could get past the server list, which is closed for the bridge, to its Direct Connection screen. Now the screen is checked before each click. Also: 500 steps never fitted into 20 s, a request over 64 KiB was refused, a cancelled `mc_play` went on for up to two minutes, and the show left recorders and files behind after an error, called a video without pictures good, and didn't correct games after a long pause. The full session passed again on all five versions, and a show with four games
- [x] Pushed

## Step 9: more versions, and Yarn's names

- [x] 9a Mojang's names for every release from 1.16. Found and fixed: commands before 1.19 and on 1.19.1 and 1.19.2, opening a world before 1.20, item ids before 1.18.2
- [x] 9b Yarn's names for every release from 1.16 to 1.21.11 (`tools/yarn_names.py`), checked by `tools/names_check.py`. Names that don't match the profile are reported in both directions
- [x] 9c `testbeds/fabric-any`: any release from 1.16 with one project
- [x] 9d Full session on ten new versions of Fabric, and on five with Yarn's names
- [x] 9e Full session on the five versions from before again, because the agent changed
- [x] 9f Fresh review, fixes ([list](results/step-9.md#what-the-review-found)), all twenty sessions again, push. The skill's branch `game-bridge-play` in skills-minecraft names these versions and goes out right after this

## Mods for one start

`mc_start` adds mods from Modrinth with their libraries, and a newer loader if they need one ([design](DESIGN.md#mods-for-one-start), [result](results/mods.md)).

- [x] Search, download, run folder, loader version, refused mods; tests first against a stand-in for Modrinth, then real Gradle
- [x] In the real game: Fabric 1.20.4 and 26.1.2, NeoForge 1.21.1
- [x] Review and merge of the pull request (2026-12-31)
- [x] Version 0.2.0 for the release
- [ ] Forge from 1.20.6 on is allowed, but nobody has tried it
- [ ] The skill `mc-game-bridge` in skills-minecraft doesn't mention `mods` yet

## Release without a build

So that a newcomer needs no clone, no JDK 21 and no build ([mc-first-mod](https://github.com/HarrytheCake/skills-minecraft/blob/main/skills/beta/mc-first-mod/SKILL.md) in skills-minecraft).

- [x] `tools/build_release.py`: the agent jar, and the server as a Python package with that jar in it. `tools/try_wheel.py` starts it the way a user does
- [x] `.github/workflows/release.yml`: a tag `v<version>` builds, tests on four Javas and makes a prerelease. Started by hand it only builds
- [x] The workflow by hand, then the tag `v0.1.0`: [released](https://github.com/HarrytheCake/cake-minecraft-mcp/releases/tag/v0.1.0) on 2026-12-29. The full session passed on 26.1.2 with the package that GitHub built
- [x] The README has the new setup. After it, `SETUP.md` of the skills `mc-game-bridge` and `mc-first-mod` no longer asks for a build

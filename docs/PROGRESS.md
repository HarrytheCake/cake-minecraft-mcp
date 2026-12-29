# Progress

What is done, and what comes next. Whoever continues starts here, then reads the [design](DESIGN.md). Each part is updated and committed as soon as it's finished. A step is pushed after a fresh reviewer has read it and its findings are fixed.

| Step | State |
|---|---|
| 1 to 3 | Done and pushed. Results: [1](results/step-1.md), [2](results/step-2.md), [3](results/step-3.md) |
| World limit (after step 3) | Reviewed, findings fixed ([result](results/step-3.md#the-world-limit-second-review)), pushed |
| 4 Compare with today's method | Done, [result](results/step-4.md): go on. Reviewed, findings fixed, pushed |
| 5 `mc_use` and `mc_call` | Works in the real game, [result](results/step-5.md). Review next |
| 6 Names check, other four versions, KubeJS | Works in the real games, [result](results/step-6.md). Review next, together with step 5 and 8a |
| 7 Skill in skills-minecraft | – |
| 8 Twelve-game test | 8a written |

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
- [ ] 5f `results/step-5.md`, review, fixes, push

## Step 6: other versions

- [x] 6a `tools/names_check.py` over all releases from 1.12: 1.19.3 to 1.21.5 fit fully, 1.17 to 1.21.8 almost. 1.20.1, 1.21.1 and 26.4.1 have the full set of names. 1.12.2 has them too, with its own way to read screens. Releases that fit fully now use the names file that fits (`releases.properties`); 1.21.5 passed a full session that way
- [x] 6b 1.20.1 Forge: real session with every tool and the KubeJS check pass (`testbeds/kubejs-1.20.1`). Found and fixed: names of mods, lists before 1.20.3, arguments ModDevGradle adds late
- [x] 6c 1.21.1 NeoForge: real session with every tool and the KubeJS check pass at the first try (`testbeds/kubejs-1.21.1`)
- [x] 6d 26.4.1 Fabric: real session with every tool passes, with typing, scrolling and Shift-click through SDL. Found and fixed: `after` of `mc_use` was read before the wait
- [x] 6e 1.12.2 Forge: names, real session with every tool passes. The agent opens the test world itself there
- [x] `tools/full_session.py`: one session with every tool, passed on all five versions in one run; they are now "supported"
- [ ] 6f `results/step-6.md`, review, fixes, push

## Step 7: skill

- [ ] 7a Skill text and KubeJS test guide, on a branch of skills-minecraft
- [ ] 7b The repo's own checks, and a try by a fresh agent
- [ ] 7c Review, fixes, push the branch

## Step 8: twelve games

- [x] 8a Direct start without Gradle, run folders of their own, more than two games (`--max-games`). Tried on 1.20.4 Fabric and 1.20.1 Forge
- [ ] 8b Memory needed for each game; settings for small games
- [ ] 8c 2, 4, 8, then 12 games, each with its own test; stop early if memory gets low
- [ ] 8d `results/step-8.md`, review, fixes, push

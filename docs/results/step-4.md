# Step 4: compared with today's method

Work in progress. The three checks were written down before the bridge was tried on them.

**Today's method:** a self-test written into the mod, started by a script (`smoke.py`) that waits for a line in the log, plus a picture of the window. One start runs one fixed list of steps.

**The rule for going on:** the bridge needs fewer game starts, and finds the same problems.

## The three checks

Each has a question that the mod's self-test doesn't answer yet, because that is the usual case: a feature is new, and nobody has written a test for it.

| # | Mod | Question | It passes when |
|---|---|---|---|
| 1 | CakeBook | Do the eight new or edited guide pages (sound, monu, chat, ui, wiki, updater, keys, cosmetic) read well in all three languages? | Every page opens, no raw Markdown or raw key names, no broken link, no text cut off |
| 2 | CakeChat | Right-click a chat tab → Hide. | The tab goes, the next one takes over, and the settings can bring it back |
| 3 | CakeDisplay | Does the "Which mobs…" page work? | It opens, "+" adds the mob in the crosshair, that mob's bar disappears, and removing the entry brings it back |

For check 1, a script puts one fault into the test copy of the guide: a random page, a random language and one of four kinds (dead link, unknown key name, unclosed bold text, dead picture). It writes the answer to a file that is opened only after both methods have had their turn.

## Today's method

The self-tests as they are, one start each, all passed:

| Self-test | Time | Code in the mod | Answers the question above? |
|---|---|---|---|
| CakeBook, one page | 65 s | 115 lines | For one page in one language: that it opens and isn't empty |
| CakeChat | 63 s | 351 lines | Partly: it hides a tab that isn't selected, and never brings one back |
| CakeDisplay | 68 s | 247 lines | Partly: it takes a picture of the page, but never uses it |

## What the first try with the bridge showed

- **Check 1 stopped after the top of each page.** The bridge couldn't scroll. Links to a heading don't help: CakeBook opens them at the top of the page.
- **Check 2 stopped at the "Add a channel tab" screen.** Its Add button stays off until a name is typed, and the bridge couldn't type.

So the bridge got two more tools before the checks went on: `mc_type` and `mc_scroll`.

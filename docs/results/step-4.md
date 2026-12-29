# Step 4: compared with today's method

The three checks were written down before the bridge was tried on them. **Result: go on.** The bridge missed nothing that today's method showed, needed no code in the mod, and could follow up on something odd without another start. It took 3 game starts instead of 4, but that count depends on what is counted ([below](#how-far-this-can-be-trusted)), and it was slower.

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

## Result

New test code was written for today's method, so that it answers the three questions. Both ways ran on the same PC, one game at a time.

| Check | Today's method | Bridge |
|---|---|---|
| 1 CakeBook, 8 pages × 3 languages | 1 start, 141 s, 52 new lines of Java | 1 start, 214 s, about 230 calls, most of them from a small script outside the mod, not counted in lines |
| 2 CakeChat, hide the selected tab and bring it back | 2 starts, 74 + 81 s, 34 new lines | 1 start, 139 s, 33 calls |
| 3 CakeDisplay, "Which mobs…" | 1 start, 73 s, 72 new lines | 1 start, 118 s, 48 calls |
| Together | **4 starts, 369 s, 158 lines** | **3 starts, 471 s, no code in the mod** |

What each found:

| | Today's method | Bridge |
|---|---|---|
| The planted fault (an unknown key name on the zh_tw CakeWiki page) | In the picture | Found, before the answer was opened |
| CakeChat works | Yes, at the second start | Yes |
| CakeDisplay works | Yes | Yes |
| CakeDisplay's red warning runs under the Done button | In the picture | Found |
| A link to a heading opens at the top of the page | Not covered | Found in the first try, which isn't counted above |

## How far this can be trusted

- **The rule "fewer starts" is met only in one way of counting.** Today's method needed its fourth start because the new test had a mistake, not the mod. The bridge had two more starts in its first try, which stopped because scrolling and typing were missing. With everything counted it's 5 starts for the bridge against 4; without both kinds of false start it's 3 against 3. The decision to go on rests on the other points: no code in the mod, nothing missed, and follow-ups without another start.
- **Today's method came second and wasn't blind.** By then the planted fault was known. The table says what its pictures show, not that somebody would have seen it.
- **"No broken link" in check 1 went unchecked in both ways.** A dead link looks like a good one. The bridge would have to click each link; code can check them all at once.
- **The bridge was slower**, for check 3 too (118 against 73 s). Each step is a call. For many pages of the same kind, code in the mod wins.
- **Repeating is free with a self-test.** The bridge has to do its steps again, or a script has to.

## What follows

- Use the bridge for a new question about a feature, for looking around, and for following up on something odd without another start.
- Keep self-tests for what must be checked again after every change.
- The keys check in CakeBook needs the whole pack: in a dev client of one mod, the other mods' keys show as names.

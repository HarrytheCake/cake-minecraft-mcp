# Results of step 3: all ten tools on Fabric 1.20.4

2026-12-28, Windows 11, 32 GB memory. **A coding agent can open a copy of a test world, run commands, open and click screens, look at pictures, read the chat and wait for log lines.** 1.20.4 Fabric is the first version with support level "supported".

## Real games

All through the MCP server, with the SDK's own client, on a Fabric 1.20.4 dev client with 57 mods.

| Check | Result |
|---|---|
| Start in a copy of the template world | In the world after 24 s. The template's files are unchanged |
| Commands: `time set`, `say` with Chinese text and quotes, `give`, `clear`, `gamerule`, an unknown one | The chat lines are right, also for the unknown one |
| Inventory by its key, slots listed, Shift-click on a stack | The stack moved from the hotbar's first slot to the inventory |
| A screen by class name, three screens that can't be opened that way | Opened; three clear refusals |
| Options → Controls → Key Binds by button text, then back with `close` | Every screen as expected |
| Click after the screen changed, on a missing button, open a screen over another | `SCREEN_CHANGED`, `NO_SUCH_WIDGET`, `SCREEN_OPEN` |
| Command while the game is paused | It says that the world's time stands still |
| Chat, log text, log pattern, no match | The right lines; `NO_MATCH` comes with the last lines |
| Chat text that looks like a log line | Read as chat, not as a log line |
| On a local multiplayer server: eight different calls | All `MULTIPLAYER_REFUSED`. Status and stop work |
| JVM argument the profile doesn't allow; test world on 1.12.2 | Refused before anything starts |
| Windows of a terminal during a whole session | None |

**The other four versions** (1.12.2, 1.20.1, 1.21.1, 26.4.1) still start, answer, click, take pictures and stop as before.

## What the real game showed

- **Commands didn't work at first.** The template world has cheats off, so every command was "unknown". The copy now has them allowed; the template stays as it is.
- The game's title screen ignores Esc, so `close` there is refused with `UNSUPPORTED_SCREEN`.
- In Minecraft's list of keys, each button's text is only the key, not the action. An agent has to compare positions there.

## What the review found

A fresh reviewer read the whole step and found no way to damage one of the author's worlds. Fixed, each with a test that failed first:

- **Clicking "Title Screen" to leave a world was reported as a frozen game.** The game forgets its waiting tasks when it leaves a world, and the bridge's question with them. It now asks again. An action is never repeated. In the real game the click now reports the title screen after 1.5 s.
- **`open_world` on 1.20.1, 1.21.1 and 26.4.1 would have ended a game whose world loads for more than 20 s.** Their loading screens are now known.
- **A template with a read-only folder, or a program sitting in the copy,** blocked every later start. The copy's folder now stays and only its content is replaced.
- **A class of the game broken by a mod's mixin** made every status fail. Now only the tools that need the class are off, and `mc_status` shows the error with the mixin's name.
- **`mc_click` by position didn't work on four versions, and `mc_status` didn't say so.** It now works on 1.20.1, 1.21.1 and 26.4.1, and 1.12.2 lists it as `not_available`.
- Smaller ones:
  - A wrong regular expression is reported at once.
  - The program that runs regular expressions ends by itself if the server is killed.
  - A server that sets its client up again still counts as multiplayer.
  - A timeout after a click or key says that it was sent.
  - Shift is let go also after leaving a world.
  - Clicks by position are refused while the game loads.

Not changed:

- While your own world is being saved after leaving it, status says `multiplayer: true` for a moment, and actions are refused.
- `mc_stop` can't cancel a start while the test world is still being copied. Cancelling the call itself works.
- A log position past the end starts again from the beginning of the log.
- A match far inside a very long line is found, but the shown line is cut before it. `log_file` has all of it.

## The world limit: second review

A fresh reviewer found no way for an agent to reach another world by itself, but three gaps. Fixed:

- **Questions about a world** (delete it? open it without a backup? repair it?) show before a world is open, so the bridge took them for plain menus. Now they can't be clicked, and closing them leads to the title screen without an answer. A mod's own question in the main menu is refused too, because it uses the same screen.
- **The marker file counts,** not only the folder's name. Delete it to keep the copy.
- **Closing works on 1.20.1, 1.21.1 and 26.4.1 as well.** Before, the list of worlds was a dead end there.
- Smaller ones: Realms counts as a world screen; a click that was withdrawn is no longer called "sent"; the time limit for regular expressions covers reading the pattern; wrong advice in `WORLD_NOT_OPENED`.

Known limits: a mod's own world list that isn't based on Minecraft's isn't recognised. The game handles a click a moment after the bridge has checked the screen, so a screen that opens by itself in that moment gets the click. Closing the question about a backup may leave that world locked until the game restarts; this follows from the code and wasn't tried in the game.

## Good to know

- `ConnectScreen` counts as `menu`. The refusal starts when the game has a connection to the server.
- An agent can click its way through the multiplayer menu onto a server. After that, only status and stop work.
- Chat lines from a server stay in the log. After leaving the server they can be read.
- The copied world is replaced at each start with `open_world`, also if somebody built in it.
- **Your own worlds are left alone,** added after the review: commands, keys and clicks are refused with `OTHER_WORLD` in every world but the copy, and in the list of worlds. `allow_other_worlds = true` in the profile lifts that; the tools can't.
- Typing, scrolling and the pause menu came with [step 4](step-4.md).
- On the other four versions, commands and screens are `not_available`. `open_world` isn't tested there.

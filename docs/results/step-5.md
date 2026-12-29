# Results of step 5: `mc_use` and `mc_call`

2026-12-28, Windows 11, 32 GB memory. **An agent can press a key in the world as a player would, and call a method of a mod whose classes the profile allows.** Every case of the [plan](../plans/2026-12-28-step-5-use-and-call.md) gave the planned answer in a real game on 1.20.4 Fabric, with the test mod in `testbeds/fabric-1.20.4`.

## `mc_use`

| Case | Result |
|---|---|
| Right-click a chest | The chest's screen is open |
| A block that counts clicks, from two sides | Counted both times, with the right side |
| A glass block in between | `NOT_IN_SIGHT`, says what is in the way, nothing pressed |
| Air, or a block too far away | `NOT_IN_SIGHT` |
| Place a block on a chest while sneaking | Placed; the chest stays closed |
| Hold a bow for 25 ticks | An arrow is shot |
| Eat bread | Food from 0 to 5 |
| Jump | The player jumps |
| A mod's own key without a screen | The mod's message in the chat |
| An unknown key; any key while a screen is open | `NO_SUCH_KEY` with similar names; `SCREEN_OPEN` |

## `mc_call`

| Case | Result |
|---|---|
| A block entity's method and field, on the server and on the client thread | Each side's own value (8 and 5) |
| A static method; a method on an object in a static field | The right values |
| A wrong name | `NO_SUCH_METHOD` with the similar ones |
| A method that exists twice | `SEVERAL_METHODS`; with its types it works |
| A method that throws | `CALL_FAILED` with the exception and its first lines |
| A class of Minecraft or Java | `CALLS_NOT_ALLOWED` |
| No block entity there; arguments that don't fit | A clear refusal |
| A method that sleeps for 12 s | `GAME_NOT_RESPONDING`. Meanwhile `mc_status` says `not_responding`; afterwards the game goes on and closes by itself |

## What the real game showed

- **`after` was read too early.** On 26.4.1 the screen opened a moment after `mc_use` had looked. It now shows the state after the wait, together with the chat.
- **A wrong parameter name was silently ignored,** so `mc_type` typed something else than meant. Now every tool refuses a parameter it doesn't know.
- Building the agent again while a game runs breaks that game's bridge, because the game still loads classes from the jar.

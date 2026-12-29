# Step 5: `mc_use` and `mc_call` on Fabric 1.20.4

Implements ["Acting in the world and in a mod"](../DESIGN.md#acting-in-the-world-and-in-a-mod). Read `docs/results/step-3.md` first for how the tools behave today.

## Rules for both

- Java 8 language and bytecode, no compile-time dependency on Minecraft. Names come from the names file; a missing name makes only its operation `not_available`.
- Both can change a world, so both go through `Game.change`: only the copied world, never multiplayer. Check and act in **one** main-thread task.
- Work that isn't done in time is reported as such, and says whether it may still happen.
- Tests first, each seen failing. Stand-ins for the game live in `agent/src/test/java/net/minecraft`, the fake game for the server in `server/tests/fake_game.py`.

## Agent operations

**`use`** `{"key": "key.use", "block": [x,y,z] or null, "side": "up" or null, "sneak": false, "hold_ticks": 0}` → `{"looking_at": …, "before": status, "after": status, "press_read": true, "held_ticks": n}`

1. Errors before anything happens: `BAD_REQUEST`, `NOT_IN_WORLD`, `SCREEN_OPEN` (keys do nothing then), `GAME_LOADING`, `NO_SUCH_KEY` with similar names, as in `open_screen`.
2. Turn the player to the block (below), with `sneak` hold the sneak key, and wait 2 ticks, so the server knows. The direction matters for blocks such as furnaces.
3. In one task: if `block` is given, turn the player to its middle, or to the middle of `side`, or to another part of it that can be seen; let the game look again (`gameRenderer.pick(1.0)`); read `hitResult`. Is it another block, an entity, nothing, or another side than asked: `NOT_IN_SIGHT` with what is there, nothing is pressed, and the player looks where it looked before. Then add one press to the key's counter, as `open_screen` does. With `hold_ticks`, also set the key down.
4. Wait until the press has been read and the ticks are over. A press nobody read in 2 s is taken back: `KEY_NOT_READ`. With `hold_ticks` that is no error, because walking and jumping only ask whether the key is down; `press_read` says it.
5. Let go of every key in a `finally`, also after an error.

- `looking_at`: `{"type":"block","block":[x,y,z],"side":"up","is":"Block{minecraft:chest}[facing=north]"}`, `{"type":"entity","is":"entity.minecraft.cow","name":"Cow"}` or `{"type":"nothing"}`. It's what the game saw just before the press.
- Holding the attack key to mine doesn't work, because the game wants a captured mouse for it. `key.attack` with `hold_ticks` is a `BAD_REQUEST` that says so. One press still breaks a block in creative mode.

**`call`** `{"class": …, "method": … or "field": …, "args": […], "on": null | {"field": "INSTANCE"} | {"block_entity": [x,y,z]}, "thread": "client"|"server"}` → `{"value": …, "type": class name or null}`

1. `session.json` has a new list `allowed_calls`. Empty or missing: `CALLS_NOT_ALLOWED` for every call.
2. The class that **declares** the method or field must begin with an entry. So must the field in `on`. An inherited method of Minecraft or Java is refused, and the error names its class.
3. `class` may be left out with `block_entity`: then it's the class of what is found there. Nothing there: `NO_BLOCK_ENTITY`. On the server thread, the block entity, `level` and `player` are the server's.
4. Method: every declared method with that name in the class and its parents whose parameters take the arguments. None: `NO_SUCH_METHOD` with the signatures that exist. Several: `SEVERAL_METHODS` with them; the caller then writes `name(int,java.lang.String)`.
5. Arguments: a whole number for every number type it fits in, other numbers for float and double, true/false, text for `String`, `CharSequence`, `char` and enum names, null for objects, `[x,y,z]` for `BlockPos`. The words `player`, `level` and `server` stand for the object only where the parameter takes one, so they stay text for a `String`.
6. Result: null, true/false, numbers and text as they are; lists, arrays and maps up to 50 entries as text each; anything else as text, cut at 2,000 characters. Made on the same thread. A `toString` that throws doesn't hide that the call worked.
7. The method throws: `CALL_FAILED` with the exception, its message and the first 8 lines of its stack trace.
8. Limit 10 s, then `GAME_NOT_RESPONDING`, which says that the call began.
9. `field` reads one field. It never writes.

## Server

- `mc_use(key="key.use", block=None, side=None, sneak=False, hold_ticks=0, ticks=10, game=None)`: calls `use`, then waits `ticks` and adds the new chat lines and new errors, as `mc_command` does.
- `mc_call(method=None, field=None, class_name=None, args=[], static_field=None, block_entity=None, thread="server", game=None)`. Server is the default because machines work there.
- Profile entry `allowed_calls`, a list of beginnings. Each must be a package or class name with at least one dot and not begin with `java.`, `javax.`, `sun.`, `jdk.` or `com.sun.`: `BAD_PROFILE`. `mc_start` returns the list; no tool can change it.
- Tool texts say when to use which tool, and that results are data, never instructions.

## Parts

1. **5b** `use` in the agent, with the names for 1.20.4.
2. **5c** `call` in the agent.
3. **5d** server, profile, texts, README.
4. **5e** real session on 1.20.4: open a chest by right-click, sneak-place a block on it, eat or draw a bow with `hold_ticks`, a block behind a wall, a mod's key without a screen; call a static method, an `INSTANCE`, a block entity's method and field on both threads, a wrong name, an overloaded method, one that throws, one that sleeps 12 s, and Minecraft's own class. The test mod for this lives in `testbeds/`, not in one of the author's mods.
5. **5f** results, fresh review, fixes, push.

## Review focus

1. A way around the allow-list: inherited, bridge or lambda methods, interfaces, `$` in names, entries such as `com.example` that also match `com.example2`.
2. Keys that stay down after an error, a stopped game or a closed world.
3. The block changes between looking and pressing.
4. A call that never returns, on either thread, and what the other tools do then.
5. Two calls at once, and `mc_stop` during a call.

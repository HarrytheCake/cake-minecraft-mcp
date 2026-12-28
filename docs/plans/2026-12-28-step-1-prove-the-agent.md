# Step 1: prove the agent. Implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Show that one Java agent can load into Minecraft 1.12.2 (Forge), 1.20.4 (Fabric) and 26.4.1 (Fabric), report the game's state, deliver one click and take one screenshot, with two games running at once.

**Architecture:** A Java 8 agent runs a small web server inside the game and reaches Minecraft through a names file. A Python package starts the project's own Gradle run task with the agent added, talks to it, and stops it. This step has no MCP tools yet: a `probe` command drives the proof.

**Tech stack:** Java 8 bytecode built with JDK 21, Gradle 9.9.4, Shadow 9.6.1, ASM 9.11.1, JUnit 5; Python 3.11+ standard library, pytest for tests only.

**Spec:** [DESIGN.md](../DESIGN.md), "Order of work" step 1.

**What comes later:** the other steps get their own plans once this one has a result.

## Global constraints

- One agent jar for every version and loader. Its classes are Java 8 bytecode (class file version 52).
- The agent has no runtime dependencies except ASM, relocated to `io.github.harrythecake.cakeminecraftmcp.shadow.asm`.
- The server listens on `127.0.0.1` only. Every request needs the token.
- The token is 32 random bytes as 64 lowercase hex characters. It never appears on a command line, in a log or in an error message.
- Protocol version is `1`.
- A project's own files are never edited. Only its run folder changes.
- Never end a process unless its ID **and** start time match `game.json`.
- At most two games at once in this step.
- No built jars, Minecraft files or mappings in the repo. No local paths, user names or e-mail addresses in committed files.
- Stage files by path, never `git add -A`. Commit locally only; never push.
- Java package: `io.github.harrythecake.cakeminecraftmcp`. Python package: `cake_minecraft_mcp`.

## Facts already checked (2026-12-28)

| Fact | Checked in |
|---|---|
| `MouseHandler.setup` registers its mouse callbacks through `GLFW.glfwSetCursorPosCallback` and `glfwSetMouseButtonCallback` | 1.20.4 game jar |
| `org.lwjgl.input.Mouse` has the static fields `x`, `y`, `eventButton`, `eventState`, `event_dx`, `event_dy`, `event_dwheel`, `event_x`, `event_y`, `event_nanos`, and the methods `next()` and `setGrabbed(boolean)` | LWJGL 2.9.4 jar |
| `SDLEvents.SDL_PushEvent(SDL_Event)`, `SDLMouse.SDL_SetWindowRelativeMouseMode(long, boolean)`, `SDLMouse.SDL_WarpMouseInWindow(long, float, float)`; event types 1024 motion, 1025 button down, 1026 button up | LWJGL SDL 3.4.3 jar |
| The names in the two Mojang names files in Task 3 | 1.20.4 and 26.4.1 game jars |
| Loom 1.19.3 and ModDevGradle 2.0.151 build their run task on `JavaExec` and don't replace its JVM arguments when it runs | Plugin jars |

The 1.12.2 names in Task 3 are **not** checked yet. Task 7 does that.

## Review focus

1. **Project path with spaces and brackets** (the Cakedition folder has both): the game still starts. → Task 5
2. **The Gradle build fails before the game starts:** the start ends at once with the last build lines, instead of waiting for the full time limit. → Task 5
3. **The author closes the game window by hand:** status says `not_running`, and the slots are free again. → Task 5
4. **`options.txt` already has the author's settings:** only the bridge's own keys change, everything else stays as it was. → Task 5
5. **The window is minimised during a screenshot:** a clear error, not an empty or old picture. → Task 9

## File structure

```
settings.gradle, build.gradle, gradle.properties, gradlew*   root build with one module: agent
agent/build.gradle
agent/src/main/java/io/github/harrythecake/cakeminecraftmcp/
  Agent.java              premain; waits for the game; writes game.json
  core/Json.java          small JSON reader and writer
  core/Session.java       reads session.json, writes game.json
  core/BridgeServer.java  web server, checks, routes
  core/BridgeError.java   error with a fixed code
  game/Names.java         loads a names file, follows paths
  game/Game.java          state, main thread, stop
  game/Screenshots.java   the game's own screenshot function
  input/Hooks.java        shared channel between changed library classes and the agent
  input/InputTransformer.java   changes the three library classes
  input/Clicker.java      interface, plus GlfwClicker, Lwjgl2Clicker, SdlClicker
agent/src/main/resources/names/<mc>-<set>.properties
protocol/*.json           shared example requests and replies
server/pyproject.toml
server/src/cake_minecraft_mcp/
  session.py  profile.py  slots.py  process.py  runfolder.py  launcher.py  client.py  probe.py  bridge.init.gradle
server/tests/
testbeds/fabric-26.4.1/  testbeds/forge-1.12.2/
docs/results/step-1.md
```

---

### Task 1: Build, JSON and session files

**Files:**
- Create: `settings.gradle`, `build.gradle`, `gradle.properties`, Gradle 9.9.4 wrapper, `agent/build.gradle`
- Create: `core/Json.java`, `core/Session.java`, `core/BridgeError.java`
- Test: `agent/src/test/java/.../core/JsonTest.java`, `SessionTest.java`

**Interfaces:**
- Produces:
  - `static Object Json.parse(String)`: returns `Map<String,Object>`, `List<Object>`, `String`, `Double`, `Boolean` or `null`; throws `IllegalArgumentException`
  - `static String Json.write(Object)`: accepts the same types and any `Number`; whole numbers have no decimal point
  - `static Session Session.read(Path folder) throws IOException`, with fields `folder`, `gameId`, `token`, `mcVersion`, `names`
  - `void Session.writeGame(Map<String,Object> game) throws IOException`
  - `BridgeError(String code, String message) extends RuntimeException`, with `code()`
  - Gradle task `:agent:shadowJar`, output `agent/build/libs/cake-minecraft-mcp-agent.jar`

- [ ] **Step 1: Set up the build.** Java toolchain 21, `options.release = 8`, Shadow `com.gradleup.shadow` 9.6.1, ASM `org.ow2.asm:asm:9.11.1` relocated as in the constraints. Manifest: `Premain-Class: io.github.harrythecake.cakeminecraftmcp.Agent`, `Can-Retransform-Classes: true`.

- [ ] **Step 2: Write the failing tests**

```java
@Test void roundTrip() {
  String s = "{\"a\":[1,2.5,true,null],\"b\":\"line\\n\\u4e2d\\\"\"}";
  assertEquals(Json.parse(s), Json.parse(Json.write(Json.parse(s))));
}
@Test void wholeNumbers()  { assertEquals("{\"n\":25599}", Json.write(Collections.singletonMap("n", 25599))); }
@Test void rejectsRest()   { assertThrows(IllegalArgumentException.class, () -> Json.parse("{} x")); }
@Test void rejectsDepth()  { assertThrows(IllegalArgumentException.class, () -> Json.parse(repeat("[", 200))); } // limit 64

// SessionTest, with session.json: protocol 1, game_id "a-1", 64 hex token, mc_version "1.20.4", names "mojang"
@Test void reads()             { assertEquals("a-1", Session.read(dir).gameId); }
@Test void refusesShortToken() { /* token "abc" */ assertThrows(IOException.class, () -> Session.read(dir)); }
@Test void refusesProtocol()   { /* protocol 2 */ assertThrows(IOException.class, () -> Session.read(dir)); }
@Test void tokenNotInErrors()  { /* valid token, protocol 2 */ assertFalse(message.contains(token)); }
@Test void writesGameWhole()   { /* writeGame, then: */ assertTrue(exists("game.json")); assertFalse(exists("game.json.tmp")); }
```

- [ ] **Step 3: Run them.** `./gradlew :agent:test` → fails, classes missing.
- [ ] **Step 4: Implement** the three classes. `writeGame` writes `game.json.tmp`, then moves it with `ATOMIC_MOVE`.
- [ ] **Step 5: Run** `./gradlew :agent:test :agent:shadowJar` → pass, jar exists. `javap -v` on `Session.class` from the jar shows `major version: 52`.
- [ ] **Step 6: Commit** `feat: agent build, JSON and session files`

---

### Task 2: Web server

**Files:**
- Create: `core/BridgeServer.java`, `protocol/ok.json`, `protocol/error.json`
- Test: `core/BridgeServerTest.java`

**Interfaces:**
- Consumes: `Json`, `BridgeError`
- Produces:
  - `interface BridgeServer.Operation { Object run(Map<String,Object> args) throws Exception; }`
  - `BridgeServer(String token, Map<String, Operation> operations)`, `int start()` (free port), `void close()`
  - Request: `POST /v1/<operation>`, header `Authorization: Bearer <token>`, JSON object body
  - Reply: `{"protocol":1,"ok":true,"result":…}` or `{"protocol":1,"ok":false,"error":{"code":…,"message":…}}`

- [ ] **Step 1: Write the failing tests**, one per row, with a real server on a free port:

| Request | Expected |
|---|---|
| right token, operation `echo` | 200, `ok` true, result equals the body |
| no token / wrong token | 401 |
| header `Origin: http://example.com` | 403 |
| `Host: example.com` | 403 (allowed: `127.0.0.1:<port>`, `localhost:<port>`) |
| `GET` | 405 |
| unknown operation | 404 |
| body over 64 KiB | 413 |
| body `[1]` or broken JSON | 400 |
| operation throws `BridgeError("NOT_IN_WORLD","…")` | 200, `ok` false, that code |
| operation throws anything else | 200, code `INTERNAL`, message is the exception's class name only |
| two slow operations of 300 ms at once | both done within 550 ms |

  Also: the server's address `isLoopbackAddress()`; the replies match `protocol/ok.json` and `protocol/error.json`.

- [ ] **Step 2: Run them** → fail.
- [ ] **Step 3: Implement** with `com.sun.net.httpserver.HttpServer`, 4 daemon threads. Compare tokens with `MessageDigest.isEqual`. Check order: Host, Origin, method, token, operation, body.
- [ ] **Step 4: Run them** → pass.
- [ ] **Step 5: Commit** `feat: local web server with token check`

---

### Task 3: Names files

**Files:**
- Create: `game/Names.java`, `names/1.20.4-mojang.properties`, `names/26.4.1-mojang.properties`, `names/1.12.2-mcp.properties`
- Test: `game/NamesTest.java` with small fake classes

**Interfaces:**
- Consumes: `BridgeError`
- Produces:
  - `static Names Names.load(String mcVersion, String set)`; `BridgeError("NOT_ON_THIS_VERSION", …)` if there is no file
  - `String get(String key)`; the same error if the key is missing
  - `boolean has(String key)`
  - `Object follow(Object start, String key)`: follows a path of `field` and `method()` steps separated by dots, looking through superclasses and private members; returns `null` as soon as a step gives `null`
  - `static Object step(Class<?> type, Object target, String step)`; `target` is `null` for static members

- [ ] **Step 1: Create the names files**

`1.20.4-mojang.properties`
```properties
client.class=net.minecraft.client.Minecraft
client.instance=getInstance()
client.run=execute
client.screen=screen
client.overlay=getOverlay()
client.level=level
client.stop=stop()
client.singleplayer=hasSingleplayerServer()
screenshot.class=net.minecraft.client.Screenshot
screenshot.method=grab
screenshot.args=folder,name,target,callback
screenshot.target=getMainRenderTarget()
```

`26.4.1-mojang.properties`: the same, except
```properties
client.screen=gui.screen()
client.overlay=gui.overlay()
screenshot.args=folder,name,target,one,callback
screenshot.target=gameRenderer.mainRenderTarget()
```

`1.12.2-mcp.properties`
```properties
client.class=net.minecraft.client.Minecraft
client.instance=getMinecraft()
client.run=addScheduledTask
client.screen=currentScreen
client.level=world
client.stop=shutdown()
client.singleplayer=isIntegratedServerRunning()
screenshot.class=net.minecraft.util.ScreenShotHelper
screenshot.method=saveScreenshot
screenshot.args=folder,name,width,height,target
screenshot.target=getFramebuffer()
```

- [ ] **Step 2: Write the failing tests**

```java
@Test void field()          { assertEquals("title", names.follow(client, "client.screen")); }
@Test void path()           { /* gui.screen() */ assertEquals("title", newNames.follow(client, "client.screen")); }
@Test void privateInParent(){ assertEquals(7, names.follow(child, "hidden")); }
@Test void nullOnTheWay()   { /* gui is null */ assertNull(newNames.follow(client, "client.screen")); }
@Test void wrongName()      { assertEquals("NOT_ON_THIS_VERSION", code(() -> names.follow(client, "missing"))); }
@Test void unknownVersion() { assertEquals("NOT_ON_THIS_VERSION", code(() -> Names.load("0.1", "mojang"))); }
```

- [ ] **Step 3: Run them** → fail. **Step 4: Implement.** **Step 5: Run them** → pass.
- [ ] **Step 6: Commit** `feat: names files with paths`

---

### Task 4: Agent start, state and stop

**Files:**
- Create: `Agent.java`, `game/Game.java`
- Test: `game/GameTest.java`, `AgentTest.java`; fake `net.minecraft.client.Minecraft` in `agent/src/test/java`

**Interfaces:**
- Consumes: everything above
- Produces:
  - Start option: `-javaagent:<agent jar>=<session folder>`
  - `Game(Names names, Object client)`; `<T> T onMainThread(Callable<T>)`: 10 seconds, then `BridgeError("GAME_NOT_RESPONDING", …)`; `Map<String,Object> status()`; `void stop()`; `Object client()`; `Names names()`
  - Operation `status` → `{"state":…, "screen":<simple class name or null>, "singleplayer":<bool>}`
  - Operation `stop` → `{}`, sent before the game closes
  - `game.json`: `protocol`, `game_id`, `port`, `pid`, `started_ms`, `java`, `mc_version`

State rules, first match wins: overlay present → `starting`; level present → `in_world`; screen `TitleScreen` or `GuiMainMenu` → `title`; no screen → `starting`; otherwise `menu`.

- [ ] **Step 1: Write the failing tests**
  - One `GameTest` per state rule above, with the fake client.
  - `onMainThread` against a blocked fake main thread, limit set to 200 ms by a package-private constructor → `GAME_NOT_RESPONDING`.
  - `AgentTest` starts a second JVM with the agent jar and the fake game, then: `game.json` appears within 10 s; `status` answers; after `stop` the JVM ends with 0.
  - The same with a missing session folder: the game runs normally, no `game.json`, and exactly one line on standard error that starts with `[cake-minecraft-mcp]`.

- [ ] **Step 2: Run them** → fail.
- [ ] **Step 3: Implement.** `premain` must return at once and never throw. A daemon thread checks every 250 ms: find the class named `client.class` with `Instrumentation.getAllLoadedClasses()`, and take the one whose `client.instance` isn't null. Never load that class yourself, because that would break mixins. For `client.run`, choose the overload that takes a `Runnable`. PID and start time come from `RuntimeMXBean` (`getName()` before `@`, `getStartTime()`), since Java 8 has no `ProcessHandle`.
- [ ] **Step 4: Run them** → pass on JDK 21, then on 17 and 25 with `-PtestJava=<n>`. Java 8 follows in Task 7.
- [ ] **Step 5: Commit** `feat: agent reports state and stops the game`

---

### Task 5: Python launcher

**Files:**
- Create: `server/pyproject.toml` and all files in `server/src/cake_minecraft_mcp/` except `probe.py`
- Test: `server/tests/test_*.py`, `server/tests/fake_game.py` (a small web server that speaks the protocol and writes `game.json`)

**Interfaces:**
- Consumes: `session.json`, `game.json`, the protocol from Task 2
- Produces:
  - `Profile.load(path) -> Profile`: `name`, `project: Path`, `gradle: list[str]`, `task`, `mc_version`, `loader`, `names`, `gradle_java: Path`, `run_dir: Path`, `start_timeout_s: int = 900`, `probe_click: tuple[int, int]`, `probe_screen: str`
  - `Slots.reserve() -> Slots`, `.release()`; raises `BridgeError("NO_FREE_SLOT", …)`
  - `process_started_ms(pid: int) -> int | None`
  - `prepare_run_folder(run_dir: Path) -> None`
  - `Launcher(agent_jar: Path, home: Path)`, `.start(profile) -> GameHandle`
  - `GameHandle`: `game_id`, `pid`, `log_path`, `call(operation, **args) -> dict`, `status() -> dict`, `stop() -> bool` (True = closed by itself)
  - `BridgeError(code, message)`

- [ ] **Step 1: Write the init script** `bridge.init.gradle`

```groovy
// Adds the bridge agent to one run task. Values come from environment variables, so no path is ever split.
gradle.allprojects { p ->
  p.tasks.withType(JavaExec).configureEach { t ->
    if (t.path == System.getenv('CAKE_MINECRAFT_MCP_TASK')) {
      t.jvmArgs("-javaagent:${System.getenv('CAKE_MINECRAFT_MCP_AGENT')}=${System.getenv('CAKE_MINECRAFT_MCP_SESSION')}".toString())
    }
  }
}
```

- [ ] **Step 2: Write the failing tests** (the fake game replaces Gradle through `profile.gradle`)

| Test | Expected |
|---|---|
| `test_start_and_stop` | `status()["state"] == "title"`, `stop() is True`, slots free |
| `test_project_path_with_spaces_and_brackets` | the same in a folder `My Pack(1)` |
| `test_build_failure_ends_early` | the command exits 1 after printing `BUILD FAILED`; `BUILD_FAILED` within 5 s; message contains that line |
| `test_window_closed_by_hand` | the fake game exits; `status()["state"] == "not_running"`; slots free |
| `test_frozen_game_is_ended` | the game ignores `stop`; limit 1 s in the test; `stop() is False`; process gone |
| `test_other_process_is_never_ended` | `game.json` has a wrong `started_ms`; `stop()` raises `NOT_OUR_GAME`; process still alive |
| `test_token_not_visible` | the token is not in the command, the added environment variables, or any error text |
| `test_options_are_kept` | existing `fov:0.5` and `guiScale:3` → `fov:0.5` stays; `guiScale:2`, `pauseOnLostFocus:false`, `onboardAccessibility:false`, `tutorialStep:none`, `joinedFirstServer:true`; the first original is saved as `options.txt.before-bridge` |
| `test_two_games_same_run_folder` | the second start raises `RUN_FOLDER_IN_USE` |
| `test_third_game` | raises `NO_FREE_SLOT` |
| `test_slots_seen_by_others` | reserving creates one free slot in each system: `<temp>/cake-smoke-slots/slot0` or `slot1` with a `pid` file, and `~/.mc-dev-client-test/slot-1` or `slot-2` with `owner.txt` |

- [ ] **Step 3: Run them.** `cd server && uv run --extra test pytest -q` → fail.
- [ ] **Step 4: Implement.**
  - Session folder: `<home>/sessions/<game_id>/`, where `game_id` is `<profile name>-<n>` with the first free `n`.
  - Command: `gradle + ["-I", <init script>, task]`, run in `project`, with `JAVA_HOME = gradle_java` and the three `CAKE_MINECRAFT_MCP_*` variables. Output goes to `gradle.log` in the session folder.
  - `process_started_ms` uses `GetProcessTimes` through `ctypes`. A difference of up to 5000 ms from `started_ms` counts as the same process.
  - `stop()`: operation `stop`, wait 20 s, then end that one process.
  - Never remove a slot this launcher didn't create.
- [ ] **Step 5: Run them** → pass.
- [ ] **Step 6: Commit** `feat: launcher with sessions, slots and safe stop`

---

### Task 6: First contact with 1.20.4 and 26.4.1

**Files:**
- Create: `server/src/cake_minecraft_mcp/probe.py`, `testbeds/fabric-26.4.1/` (`build.gradle`, `settings.gradle`, `gradle.properties`, wrapper, a `fabric.mod.json` with id `bridge_testbed`, no code), `profiles/example.toml`

**Interfaces:**
- Consumes: `Launcher`, `Profile`
- Produces: `python -m cake_minecraft_mcp.probe <profile> [<profile>] --checks status[,click,screenshot] [--out FOLDER]`; prints one `PASS` or `FAIL` line per check and game; exits 0 only if all pass

- [ ] **Step 1: Write `probe.py`** with the check `status`: reach `title` within `start_timeout_s`, answer `status` 20 times, slowest answer under 1 s, then `stop()` returns True.
- [ ] **Step 2: Run it on 1.20.4.** Use the unchanged CakeProbe project: task `:1.20.4:fabric:runClient`, `gradle = ["gradlew.bat", "-Pcake.versions=1.20.4", "--console=plain"]`, `run_dir = "1.20.4/fabric/run"`, `names = "mojang"`, JDK 25 for Gradle. The profile goes in the local profiles folder, not in the repo. Note `git status` of that project before and after.
  Expected: `PASS status`, exit 0, and no difference in `git status`.
- [ ] **Step 3: Create the 26.4.1 test project.** Loom 1.20.2 with the plugin `net.fabricmc.fabric-loom` (no remapping), Fabric Loader 0.20.1, Java 25, no Fabric API. Take the newest Gradle already in the local cache that Loom accepts.
- [ ] **Step 4: Run the probe on 26.4.1.** Expected: `PASS status`, exit 0.
- [ ] **Step 5: If a version fails,** find the cause first with superpowers:systematic-debugging. If the agent approach itself can't work there, **stop the plan** and report to the author.
- [ ] **Step 6: Commit** `feat: probe reaches 1.20.4 and 26.4.1`

---

### Task 7: First contact with 1.12.2

**Author's decision needed first:** this needs a full JDK 8. Ask before installing it, and name the exact package.

**Files:**
- Create: `testbeds/forge-1.12.2/` (RetroFuturaGradle 2.0.10, Gradle 8.8 wrapper, Forge 14.23.5.2864 if the plugin accepts it, otherwise its default; a mod class with id `bridge_testbed` and nothing else)
- Modify: `names/1.12.2-mcp.properties` if a name is wrong

- [ ] **Step 1: Ask the author, then install JDK 8.** Point the toolchain at that install; don't let Gradle download another one.
- [ ] **Step 2: Check the names.** Run `javap -p` on the game jar the plugin produced, for `Minecraft` and `ScreenShotHelper`. Every name in `1.12.2-mcp.properties` must be there. Correct the file if not.
- [ ] **Step 3: Run the agent tests on Java 8.** `./gradlew :agent:test -PtestJava=8` → pass.
- [ ] **Step 4: Run the probe.** `names = "mcp"`, task `:runClient`. Expected: `PASS status`, exit 0. For a failure, follow Task 6, step 5.
- [ ] **Step 5: Commit** `feat: probe reaches Forge 1.12.2`

---

### Task 8: Clicks

**Files:**
- Create: `input/Hooks.java`, `input/InputTransformer.java`, `input/Clicker.java`, `input/GlfwClicker.java`, `input/Lwjgl2Clicker.java`, `input/SdlClicker.java`
- Modify: `Agent.java`, `probe.py`
- Test: `input/InputTransformerTest.java` with fake library classes of the same names

**Interfaces:**
- Consumes: `Game.onMainThread`
- Produces:
  - `static Clicker Clicker.find(ClassLoader gameLoader)`: SDL, then GLFW, then LWJGL 2, by which library class is already loaded
  - `int[] windowSize()`, `void click(double x, double y, int button)` in window pixels from the top left; both run on the main thread
  - Operation `click {"x":…,"y":…,"button":0}` → `{"before":<status>,"after":<status>}`, where `after` is read two main-thread turns later
  - Operation `window` → `{"width":…,"height":…}`

How each library works:

| Library | Click | Keep the mouse free |
|---|---|---|
| GLFW | Remember the callbacks given to `glfwSetCursorPosCallback` and `glfwSetMouseButtonCallback`; call them: position, press, release | `glfwSetInputMode(w, 0x33001, 0x34003)` becomes `(w, 0x33001, 0x34001)`; `glfwSetCursorPos` does nothing |
| LWJGL 2 | `Mouse.next()` first takes from the bridge's queue, fills the `event*` fields and `x`, `y`, and returns true. Y counts from the bottom | `setGrabbed(true)` becomes `setGrabbed(false)` |
| SDL | `SDL_PushEvent`: motion, button down, button up, with the window's ID | `SDL_SetWindowRelativeMouseMode(w, true)` becomes `false`; `SDL_WarpMouseInWindow` does nothing |

**Class loaders:** a changed library class can't see the agent's classes on every loader. It may use JDK types only. `Hooks` therefore puts a `java.util.function.Function<Object[], Object>` into `System.getProperties()` under the key `cakeminecraftmcp.hook`, and the changed code fetches it there. If it's missing, the library behaves as normal.

- [ ] **Step 1: Write the failing tests** for each fake library
  - A registered GLFW callback receives position, press and release, in that order, with the right numbers.
  - LWJGL 2: after `click(10, 20, 0)` in a window 480 high, `next()` returns true with `event_x == 10`, `event_y == 459`, `eventButton == 0`, `eventState == true`; then once more with `eventState == false`; then the real queue follows.
  - Mouse capture calls arrive changed as in the table; other `glfwSetInputMode` calls arrive unchanged.
  - Without the property, every method behaves as the original.
  - A transformer error leaves the class unchanged and prints one `[cake-minecraft-mcp]` line.
- [ ] **Step 2: Run them** → fail. **Step 3: Implement.** Register the transformer in `premain`, before the game loads its libraries. SDL is reached by reflection, so the agent needs no LWJGL at build time. **Step 4: Run them** → pass on every JDK.
- [ ] **Step 5: Add the check `click` to the probe.** The run folder sets GUI scale 2, so window pixel = GUI coordinate × 2.
  - A click at GUI (1, 1) leaves the screen unchanged.
  - A click at the profile's `probe_click` opens the profile's `probe_screen`: `OptionsScreen` on 1.20.4 and 26.4.1, `GuiOptions` on 1.12.2. On an 854×480 window the vanilla Options button is near GUI (163, 202). Check the real position on each version once by eye.
- [ ] **Step 6: Run the probe** on all three versions → `PASS click`. While it runs, move the mouse in another window: the game must not capture it.
- [ ] **Step 7: Commit** `feat: clicks through LWJGL 2, GLFW and SDL`

---

### Task 9: Screenshots

**Files:**
- Create: `game/Screenshots.java`
- Modify: `Agent.java`, `client.py`, `probe.py`
- Test: `game/ScreenshotsTest.java`

**Interfaces:**
- Consumes: `Game`, `Names`, `Clicker.windowSize()`
- Produces: operation `screenshot` → `{"path":<absolute PNG path>,"width":…,"height":…}`; `BridgeError("SCREENSHOT_FAILED", …)` otherwise

- [ ] **Step 1: Write the failing tests** with a fake screenshot class for each `screenshot.args` list
  - `folder,name,target,callback`, `folder,name,target,one,callback` and `folder,name,width,height,target` each call the right overload.
  - A file that is written late is still found; a file that never appears gives `SCREENSHOT_FAILED` after 10 s (200 ms in the test).
  - A window size of 0×0 gives `SCREENSHOT_FAILED` with "window is minimised" and calls nothing.
- [ ] **Step 2: Run them** → fail.
- [ ] **Step 3: Implement.** The file name is `bridge-<game id>-<n>.png`. Pass the run folder as `folder`: Minecraft adds `screenshots/` itself. `one` is the number 1. Wait off the main thread until the PNG ends with an `IEND` chunk, and read width and height from its header.
- [ ] **Step 4: Run them** → pass.
- [ ] **Step 5: Add the check `screenshot` to the probe:** one picture of the title screen and one after the click. Both have the window's size, and their pixels differ. Copy them to `--out`.
- [ ] **Step 6: Run the probe** on all three versions. **Look at every picture:** it must show the right screen, upright, with normal colours. On one version also minimise the window by hand → `SCREENSHOT_FAILED`.
- [ ] **Step 7: Commit** `feat: screenshots through the game's own function`

---

### Task 10: Two games at once, results and decision

**Files:**
- Modify: `probe.py`
- Create: `docs/results/step-1.md`, `README.md`

- [ ] **Step 1: Let the probe run two profiles at once.** Both games go through all checks at the same time. Game A clicks first while game B waits; B's screen must not change. Then the other way round.
- [ ] **Step 2: Check free memory before each start.** Below 6 GB free, refuse with `NOT_ENOUGH_MEMORY`. Test it with a replaced memory function.
- [ ] **Step 3: Run it** with 1.20.4 and 26.4.1, then with 1.20.4 and 1.12.2. Expected: all `PASS`, no process left over, all slots free.
- [ ] **Step 4: Run every test once more:** `:agent:test` on Java 8, 17, 21 and 25, and pytest.
- [ ] **Step 5: Write the results.** For each version: each check's result, start time, memory used by the game and by Gradle, slowest status answer, and anything not tested. The memory numbers are the basis for the twelve-game test. No local paths.
- [ ] **Step 6: Write a short README:** what it is, that it's an early test, what has been shown to work, and the safety rules.
- [ ] **Step 7: Commit** `docs: results of step 1`
- [ ] **Step 8: Report to the author** and ask whether the design holds before planning step 2.

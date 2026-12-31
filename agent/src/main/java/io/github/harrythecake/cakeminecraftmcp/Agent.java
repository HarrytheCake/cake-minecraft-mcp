package io.github.harrythecake.cakeminecraftmcp;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer;
import io.github.harrythecake.cakeminecraftmcp.core.Log;
import io.github.harrythecake.cakeminecraftmcp.core.Session;
import io.github.harrythecake.cakeminecraftmcp.game.Call;
import io.github.harrythecake.cakeminecraftmcp.game.Game;
import io.github.harrythecake.cakeminecraftmcp.game.GameOperations;
import io.github.harrythecake.cakeminecraftmcp.game.Names;
import io.github.harrythecake.cakeminecraftmcp.game.Play;
import io.github.harrythecake.cakeminecraftmcp.game.Screens;
import io.github.harrythecake.cakeminecraftmcp.game.Screenshots;
import io.github.harrythecake.cakeminecraftmcp.input.ClickOperations;
import io.github.harrythecake.cakeminecraftmcp.input.Clicker;
import io.github.harrythecake.cakeminecraftmcp.input.Hooks;
import io.github.harrythecake.cakeminecraftmcp.input.InputTransformer;
import java.io.File;
import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Java starts this before the game: -javaagent:&lt;jar&gt;=&lt;session folder&gt;. It must never stop the game from starting. */
public final class Agent {
	/** What each set of names calls the game. */
	private static final String MOJANG_CLIENT = "net.minecraft.client.Minecraft", YARN_CLIENT = "net.minecraft.client.MinecraftClient";

	private Agent() {}

	public static void premain(String folder, Instrumentation java) {
		Path at = Paths.get(folder == null ? "" : folder);
		try {
			Session session = Session.read(at);
			Names names = Names.load(session.mcVersion, session.names);
			Hooks hooks = new Hooks(session.quietStart, session.ignoreInput);
			hooks.install();
			java.addTransformer(new InputTransformer(hooks)); // before the game loads its input library
			daemon("cake-minecraft-mcp start", () -> {
				try {
					connect(session, names, hooks, java);
				} catch (Throwable t) {
					notActive(at, t);
				}
			});
		} catch (Throwable t) {
			notActive(at, t);
		}
	}

	/** Tells the log and the waiting server. */
	private static void notActive(Path folder, Throwable why) {
		String message = why.getMessage() == null ? why.toString() : why.getMessage();
		Log.line("not active: " + message);
		if (!Files.isDirectory(folder) || !Files.isRegularFile(folder.resolve("session.json"))) return;
		Map<String, Object> error = process();
		error.put("code", why instanceof BridgeError ? ((BridgeError) why).code() : "AGENT_FAILED");
		error.put("message", message);
		try {
			Session.write(folder, "error.json", error);
		} catch (IOException e) {
			Log.line("could not write error.json: " + e);
		}
	}

	/** What the server needs to recognise this process. */
	private static Map<String, Object> process() {
		RuntimeMXBean jvm = ManagementFactory.getRuntimeMXBean(); // Java 8 has no ProcessHandle
		Map<String, Object> info = new LinkedHashMap<>();
		info.put("protocol", Session.PROTOCOL);
		info.put("pid", Long.valueOf(jvm.getName().split("@")[0]));
		info.put("started_ms", jvm.getStartTime());
		return info;
	}

	private interface Work {
		void run() throws Exception;
	}

	private static void daemon(String name, Work work) {
		Thread t = new Thread(() -> {
			try {
				work.run();
			} catch (Throwable e) {
				Log.line("stopped: " + e);
			}
		}, name);
		t.setDaemon(true);
		t.start();
	}

	private static void connect(Session session, Names names, Hooks hooks, Instrumentation java) throws IOException, InterruptedException {
		Game game = new Game(names, waitForClient(names, java), session.allowOtherWorlds);
		int port = new BridgeServer(session.token, operations(game, session, hooks)).start();

		Map<String, Object> info = process();
		info.put("game_id", session.gameId);
		info.put("port", port);
		info.put("java", System.getProperty("java.version"));
		info.put("mc_version", session.mcVersion);
		Session.write(session.folder, "game.json", info);
		Log.line("active for " + session.gameId);
	}

	private static Map<String, BridgeServer.Operation> operations(Game game, Session session, Hooks hooks) {
		Map<String, BridgeServer.Operation> operations = new HashMap<>();
		operations.put("status", args -> game.status());
		game.needs("stop", () -> game.names().check(game.client().getClass(), "client.stop"));
		operations.put("stop", args -> {
			game.require("stop"); // on the main thread: a frozen game must report an error here, not a false "ok"
			daemon("cake-minecraft-mcp stop", () -> {
				Thread.sleep(200); // let the reply go out first
				game.stop();
			});
			return Collections.emptyMap();
		});
		Clicker clicker = Clicker.of(hooks);
		Screens screens = new Screens(game);
		new GameOperations(game, screens).addTo(operations);
		io.github.harrythecake.cakeminecraftmcp.input.FastBuilder.addTo(operations, game); // trial
		io.github.harrythecake.cakeminecraftmcp.input.MapScreen.addTo(operations, game); // trial
		new Call(game, session.allowedCalls).addTo(operations);
		ClickOperations clicks = new ClickOperations(game, clicker, screens);
		clicks.addTo(operations);
		new Play(game, screens, clicks.input()).addTo(operations);
		// the game's folder is its working directory in every dev run
		Screenshots screenshots = new Screenshots(game, clicker::windowSize, new File("").getAbsoluteFile(), session.gameId);
		game.needs("screenshot", screenshots::check);
		operations.put("screenshot", args -> {
			game.require("screenshot");
			return screenshots.take(args);
		});
		return operations;
	}

	private static Object waitForClient(Names names, Instrumentation java) throws InterruptedException {
		String name = names.get("client.class");
		while (true) {
			Thread.sleep(250);
			if (!isRunning(name)) {
				boolean yarn = name.equals(YARN_CLIENT);
				if (!isRunning(yarn ? MOJANG_CLIENT : YARN_CLIENT)) continue;
				throw new BridgeError("NOT_ON_THIS_VERSION", "This project uses the names of " + (yarn ? "Mojang" : "Yarn") + ", but its profile says otherwise. "
						+ "The author has to set names = \"" + (yarn ? "mojang" : "yarn") + "\" there.");
			}
			for (Class<?> type : java.getAllLoadedClasses()) {
				if (!type.getName().equals(name)) continue;
				Object client = Names.step(type, null, names.get("client.instance"));
				if (client != null) return client;
			}
		}
	}

	/**
	 * True once a thread runs code of this class. Until then the class may be loaded but not initialised, and asking it
	 * for its instance would initialise Minecraft on our thread.
	 */
	private static boolean isRunning(String className) {
		for (StackTraceElement[] stack : Thread.getAllStackTraces().values()) {
			for (StackTraceElement frame : stack) {
				if (frame.getClassName().equals(className) && !frame.getMethodName().equals("<clinit>")) return true;
			}
		}
		return false;
	}
}

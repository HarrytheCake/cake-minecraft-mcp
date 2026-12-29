package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.Log;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;

/** The running game, reached through a names file. */
public final class Game {
	private static final long LIMIT_MS = 10_000;
	private static final long REPEAT_MS = 250;
	/** The folder of the bridge's copy of a world, the same as in the server's worldcopy.py. */
	private static final String OUR_WORLD = "cake-minecraft-mcp";
	/** Shows that the bridge made it. An author who wants to keep it deletes this file. The run folder is the working directory. */
	private static final File MARKER = new File("saves/" + OUR_WORLD + "/cake-minecraft-mcp-copy.txt");

	private final Names names;
	private final Object client;
	private final Method run;
	private final long limitMs;
	private final boolean allowOtherWorlds;
	private final HandOver handOver = new HandOver();
	/** Known once the first work has run. */
	private volatile Thread mainThread;
	private final Map<String, Runnable> needs = new LinkedHashMap<>();
	/** The names of all screens that {@link #change} refuses are here, and the class all screens come from. */
	private static final String[] SCREENS = {"client.join_screens", "client.server_screens", "client.world_screens", "client.world_questions", "screen.class"};
	/** Why no screen can be told from another in this game, or empty. Main thread only; null until the first question. */
	private String unknownScreens;
	/** Operation → why it can't work on this version. Main thread only; null until the first question. */
	private Map<String, String> missing;

	public Game(Names names, Object client) {
		this(names, client, false);
	}

	/** The author's own worlds are changed only if they allow it. */
	public Game(Names names, Object client, boolean allowOtherWorlds) {
		this(names, client, LIMIT_MS, allowOtherWorlds);
	}

	public Game(Names names, Object client, long limitMs) {
		this(names, client, limitMs, false);
	}

	private Game(Names names, Object client, long limitMs, boolean allowOtherWorlds) {
		this.names = names;
		this.client = client;
		this.limitMs = limitMs;
		this.allowOtherWorlds = allowOtherWorlds;
		this.run = findRun(client.getClass(), names.get("client.run"));
	}

	private static Method findRun(Class<?> type, String name) {
		try {
			return Names.open(type.getMethod(name, Runnable.class));
		} catch (NoSuchMethodException e) {
			throw new BridgeError(Names.MISSING, type.getName() + " has no " + name + "(Runnable).");
		}
	}

	public Object client() {
		return client;
	}

	public Names names() {
		return names;
	}

	/**
	 * Runs the work once on the game's main thread and waits. Work that is too late is cancelled, never done afterwards.
	 * A game that leaves a world forgets the tasks that wait, so the work is handed in again until it has run.
	 */
	public <T> T onMainThread(Callable<T> work) {
		return onMainThread(work, Math.min(REPEAT_MS, limitMs / 4));
	}

	private <T> T onMainThread(Callable<T> work, long repeatMs) {
		boolean[] began = {false};
		FutureTask<T> task = new FutureTask<>(() -> {
			mainThread = Thread.currentThread();
			synchronized (began) {
				began[0] = true;
			}
			return work.call();
		});
		try {
			return handOver.run(task, () -> {
				give(task);
				return null;
			}, limitMs, repeatMs);
		} catch (TimeoutException e) {
			synchronized (began) {
				throw new BridgeError("GAME_NOT_RESPONDING", began[0]
						? "The game's main thread began this but didn't finish within " + limitMs + " ms. It may still happen, so look before you repeat it."
						: "The game's main thread didn't answer within " + limitMs + " ms. It may be loading or frozen.");
			}
		} catch (ExecutionException e) {
			throw Names.unchecked(e.getCause());
		}
	}

	private void give(Runnable work) {
		try {
			run.invoke(client, work);
		} catch (InvocationTargetException e) {
			throw Names.unchecked(e.getCause());
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * Like {@link #onMainThread}, but not in a multiplayer world: there, automated play can break the server's rules. If the
	 * game forgets the work, it isn't handed in again, because by then it could hit something else.
	 */
	public <T> T act(Callable<T> work) {
		return onMainThread(() -> {
			refuseMultiplayer();
			return work.call();
		}, limitMs);
	}

	private void refuseMultiplayer() {
		Boolean multiplayer = multiplayer();
		if (multiplayer == null) {
			throw new BridgeError("MULTIPLAYER_REFUSED", "The bridge can't tell whether this is a multiplayer world, so it does nothing here.");
		}
		if (multiplayer) throw new BridgeError("MULTIPLAYER_REFUSED", "The game is on a multiplayer server. The bridge only acts in singleplayer.");
	}

	/**
	 * Like {@link #act}, for work that can change a world: only the bridge's copy, unless the author allows others. Never on
	 * the way onto a server.
	 */
	public <T> T change(Callable<T> work) {
		return act(() -> {
			if (!unknownScreens().isEmpty()) throw new BridgeError(Names.MISSING, unknownScreens());
			if (shows("client.join_screens")) {
				throw new BridgeError("MULTIPLAYER_REFUSED", "This screen is about servers or other players, and the bridge only acts in singleplayer. mc_open_screen with close leaves it.");
			}
			if (!allowOtherWorlds) refuseOtherWorlds();
			return work.call();
		});
	}

	/** If the game calls its screens something else, the lists fit none of them, and a click could lead anywhere. */
	private String unknownScreens() {
		if (unknownScreens == null) {
			List<String> gone = new ArrayList<>();
			for (String key : SCREENS) {
				if (!names.has(key)) continue;
				for (String name : names.get(key).split(",")) {
					if (!name.endsWith(".") && !exists(name)) gone.add(name);
				}
			}
			unknownScreens = gone.isEmpty() ? "" : "This game has no " + String.join(", ", gone) + ". So the bridge can't tell which screens lead to a server or to the author's worlds, and "
					+ "changes nothing. Check mc_version and names in the profile; Forge's own names of 1.16 aren't supported.";
		}
		return unknownScreens;
	}

	private boolean exists(String type) {
		try {
			Class.forName(type, false, client.getClass().getClassLoader());
			return true;
		} catch (ClassNotFoundException e) {
			return false;
		} catch (RuntimeException | LinkageError e) { // it's there, but a mod broke it
			return true;
		}
	}

	private void refuseOtherWorlds() {
		String why;
		try {
			if (shows("client.world_screens")) {
				why = "This screen can change or delete the author's worlds. mc_open_screen with close leaves it.";
			} else if (asksAboutWorld() && !(Boolean) names.follow(client, "client.singleplayer")) {
				why = "This question can be about one of the author's worlds, so only the author can answer it. mc_open_screen with close leaves it.";
			} else if (names.follow(client, "client.level") == null && !(Boolean) names.follow(client, "client.singleplayer")) {
				return;
			} else if (OUR_WORLD.equals(names.follow(client, "client.world_folder")) && MARKER.isFile()) {
				return;
			} else {
				why = "The open world isn't the bridge's copy, so it isn't changed. Start the game with open_world.";
			}
		} catch (RuntimeException e) { // a missing name, or something a mod broke
			why = "The bridge can't tell which world is open, so it changes nothing.";
		}
		throw new BridgeError("OTHER_WORLD", why + " Only the author can allow other worlds, with allow_other_worlds = true in the profile.");
	}

	/** For versions that can't start with a world: opens the bridge's copy, and no other. Doesn't wait until it's open. */
	public void openWorld() {
		act(() -> {
			refuseOpenWorld();
			return null;
		});
		later(() -> {
			try { // again, because the author or another request may have opened one meanwhile
				refuseMultiplayer();
				refuseOpenWorld();
			} catch (BridgeError e) {
				Log.line("the test world isn't opened: " + e.getMessage());
				return;
			}
			String[] words = worldWords();
			Object[] given = new Object[words.length];
			for (int i = 0; i < words.length; i++) given[i] = words[i].equals("name") ? OUR_WORLD : words[i].equals("screen") ? names.follow(client, "client.screen") : null;
			names.call(client.getClass(), client, "client.open_world", given);
		});
	}

	private void refuseOpenWorld() {
		if (names.follow(client, "client.level") != null || (Boolean) names.follow(client, "client.singleplayer")) {
			throw new BridgeError("WORLD_OPEN", "A world is open already.");
		}
		if (!MARKER.isFile()) throw new BridgeError("OTHER_WORLD", "There is no copy of a template world.");
	}

	void checkOpenWorld() {
		String[] words = worldWords();
		Class<?>[] given = new Class<?>[words.length];
		for (int i = 0; i < words.length; i++) given[i] = words[i].equals("name") ? String.class : words[i].equals("screen") ? names.check(client.getClass(), "client.screen") : null;
		names.checkCall(client.getClass(), "client.open_world", given);
	}

	/** name: the world's folder. screen: the one before, to go back to. null: nothing. */
	private String[] worldWords() {
		return names.words("client.open_world_args", "name");
	}

	/** A question that may delete or change a world. It shows before one is open. Main thread only. */
	boolean asksAboutWorld() {
		return names.follow(client, "client.level") == null && shows("client.world_questions");
	}

	/** Runs the work after everything the main thread already has to do. Doesn't wait, and is never cancelled. */
	public void later(Runnable work) {
		if (Thread.currentThread() == mainThread) give(work);
		else handOver.later(() -> give(work));
	}

	/** The class of the game stored under the key. Loads it, but runs nothing of it. */
	public Class<?> type(String key) {
		String name = names.get(key);
		try {
			return Class.forName(name, false, client.getClass().getClassLoader());
		} catch (ClassNotFoundException e) {
			throw new BridgeError(Names.MISSING, "There is no " + name + " in this game.");
		} catch (RuntimeException | LinkageError e) {
			throw new BridgeError(Names.MISSING, "The game can't load its class " + name + ", perhaps because of a mod: " + reasons(e));
		}
	}

	/** The game's own object for the position of a block. */
	Object pos(int[] at) {
		try {
			return type("pos.class").getConstructor(int.class, int.class, int.class).newInstance(at[0], at[1], at[2]);
		} catch (InvocationTargetException e) {
			throw Names.unchecked(e.getCause());
		} catch (ReflectiveOperationException e) {
			throw new BridgeError(Names.MISSING, "This version makes positions in another way.");
		}
	}

	/** The check throws {@link Names#MISSING} if this version lacks a name the operation needs. Before the first request only. */
	public void needs(String operation, Runnable check) {
		needs.put(operation, check);
	}

	/** Throws if this version lacks a name the operation needs. */
	public void require(String operation) {
		String why = onMainThread(() -> missing().get(operation));
		if (why != null) throw new BridgeError(Names.MISSING, why);
	}

	/** Checked on the main thread, because it can load classes of the game. */
	private Map<String, String> missing() {
		if (missing == null) {
			Map<String, String> found = new LinkedHashMap<>();
			if (!unknownScreens().isEmpty()) found.put("change", unknownScreens());
			needs.forEach((operation, check) -> {
				String why = whyMissing(check);
				if (why != null) found.put(operation, why);
			});
			missing = found;
		}
		return missing;
	}

	private static String whyMissing(Runnable check) {
		try {
			check.run();
			return null;
		} catch (BridgeError e) {
			if (!Names.MISSING.equals(e.code())) throw e;
			return e.getMessage();
		} catch (RuntimeException | LinkageError e) { // a class of the game that a mod broke; the rest may still work
			return "Something in the game is broken, perhaps by a mod: " + reasons(e);
		}
	}

	/** The error and its causes: with mixins, only the last one names the mod. */
	private static String reasons(Throwable error) {
		StringBuilder text = new StringBuilder();
		int depth = 0;
		for (Throwable t = error; t != null && depth++ < 5; t = t.getCause()) {
			String message = String.valueOf(t.getMessage());
			text.append(depth == 1 ? "" : " <- ").append(t.getClass().getSimpleName()).append(": ")
					.append(message, 0, Math.min(300, message.length()));
		}
		return text.toString();
	}

	private boolean fits(String key) {
		return whyMissing(() -> names.check(client.getClass(), key)) == null;
	}

	public Map<String, Object> status() {
		return onMainThread(() -> {
			Map<String, Object> status = statusNow();
			List<Map<String, Object>> list = new ArrayList<>();
			missing().forEach((operation, why) -> {
				Map<String, Object> entry = new LinkedHashMap<>();
				entry.put("operation", operation);
				entry.put("why", why);
				list.add(entry);
			});
			status.put("not_available", list);
			return status;
		});
	}

	/** The current screen, or null. Main thread only. */
	Object screen() {
		return names.follow(client, "client.screen");
	}

	/** Width and height in GUI coordinates. Main thread only. */
	public int[] guiSize() {
		Object window = client;
		if (names.has("client.gui_class")) { // 1.12.2 calculates it anew each time
			try {
				window = guiClass().newInstance(client);
			} catch (InvocationTargetException e) {
				throw Names.unchecked(e.getCause());
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException(e);
			}
		}
		return new int[] {(Integer) names.follow(window, "client.gui_width"), (Integer) names.follow(window, "client.gui_height")};
	}

	private Constructor<?> guiClass() {
		for (Constructor<?> c : type("client.gui_class").getConstructors()) {
			if (c.getParameterCount() == 1 && c.getParameterTypes()[0].isInstance(client)) return c;
		}
		throw new BridgeError(Names.MISSING, names.get("client.gui_class") + " isn't made from the client.");
	}

	/** Throws if this version lacks a name {@link #guiSize} needs. */
	public void checkGuiSize() {
		Class<?> type = names.has("client.gui_class") ? guiClass().getDeclaringClass() : client.getClass();
		names.check(type, "client.gui_width");
		names.check(type, "client.gui_height");
	}

	/** While the game loads its resources, it ignores clicks and keys. Main thread only. */
	public void refuseWhileLoading() {
		if (names.has("client.overlay") && names.follow(client, "client.overlay") != null) {
			throw new BridgeError("GAME_LOADING", "The game is loading and ignores clicks and keys. Try again when status no longer says starting.");
		}
	}

	/** False without a world. Null if the bridge can't tell. Main thread only. */
	private Boolean multiplayer() {
		try {
			if (names.follow(client, "client.level") == null && !shows("client.server_screens")) return false;
			return !(Boolean) names.follow(client, "client.singleplayer");
		} catch (RuntimeException e) { // a missing name, or something a mod broke
			return null;
		}
	}

	/** Whether the current screen is one of the classes listed under the key. */
	private boolean shows(String key) {
		return names.has(key) && isOneOf(screen(), key);
	}

	/** Also if it inherits from one. An entry with a dot at its end stands for all classes of that package. */
	private boolean isOneOf(Object screen, String key) {
		if (screen == null || !names.has(key)) return false;
		String[] entries = names.get(key).split(",");
		for (Class<?> c = screen.getClass(); c != null; c = c.getSuperclass()) {
			for (String entry : entries) {
				if (entry.endsWith(".") ? c.getName().startsWith(entry) : c.getName().equals(entry)) return true;
			}
		}
		return false;
	}

	/** Only on the main thread. A value whose name is missing is null, and the state "unknown" if it depends on that. */
	public Map<String, Object> statusNow() {
		boolean hasOverlay = names.has("client.overlay"); // older versions have none
		boolean knowsOverlay = !hasOverlay || fits("client.overlay");
		boolean knowsLevel = fits("client.level");
		boolean knowsScreen = fits("client.screen");
		Object overlay = hasOverlay && knowsOverlay ? names.follow(client, "client.overlay") : null;
		Object level = knowsLevel ? names.follow(client, "client.level") : null;
		Object screen = knowsScreen ? names.follow(client, "client.screen") : null;
		String screenName = screen == null ? null : simpleName(screen.getClass());

		String state;
		if (overlay != null) state = "starting";
		else if (!knowsOverlay) state = "unknown";
		else if (isOneOf(screen, "client.loading_screens")) state = "loading_world";
		else if (level != null) state = "in_world";
		else if ("TitleScreen".equals(screenName) || "GuiMainMenu".equals(screenName)) state = "title";
		else if (!knowsLevel || !knowsScreen) state = "unknown";
		else state = screen == null ? "starting" : "menu";

		Map<String, Object> status = new LinkedHashMap<>();
		status.put("state", state);
		status.put("screen", screenName);
		status.put("singleplayer", fits("client.singleplayer") ? names.follow(client, "client.singleplayer") : null);
		status.put("multiplayer", multiplayer());
		status.put("tick", fits("client.tick") ? ScreenReader.orElse(null, () -> names.follow(client, "client.tick")) : null);
		return status;
	}

	/** Class.getSimpleName fails on some generated classes, and is empty for anonymous ones. */
	static String simpleName(Class<?> type) {
		String name = type.getName();
		name = name.substring(name.lastIndexOf('.') + 1);
		String inner = name.substring(name.lastIndexOf('$') + 1);
		return inner.isEmpty() || Character.isDigit(inner.charAt(0)) ? name : inner;
	}

	/** Doesn't wait, and is never cancelled: the caller already knows that the game stops, however busy it is now. */
	public void stop() {
		later(() -> {
			try {
				names.follow(client, "client.stop");
			} catch (Throwable t) { // some versions swallow it
				Log.line("the game can't stop: " + t);
			}
		});
	}
}

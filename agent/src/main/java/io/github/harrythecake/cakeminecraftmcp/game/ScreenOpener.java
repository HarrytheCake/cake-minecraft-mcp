package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.Args;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.Log;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;

/** Opens a screen by key mapping or class, or closes one, and waits until another screen shows. */
final class ScreenOpener {
	/** LWJGL 2's code. */
	private static final int OLD_ESCAPE = 1;

	private final Game game;
	private final Names names;
	private final Screens screens;
	private final Keys keys;
	private final long limitMs;

	ScreenOpener(Game game, Screens screens, long limitMs) {
		this.game = game;
		this.names = game.names();
		this.screens = screens;
		this.keys = new Keys(game);
		this.limitMs = limitMs;
	}

	/** Throws if this version lacks a name that opening needs. */
	void check() {
		checkClose();
		keys.check();
	}

	/** Throws if this version lacks a name that closing needs. */
	void checkClose() {
		Class<?> client = game.client().getClass();
		names.check(client, "client.screen");
		if (names.has("screen.key")) {
			names.checkCall(game.type("screen.class"), "screen.key", char.class, int.class);
		} else {
			names.check(game.type("screen.class"), "screen.closes_on_esc");
			names.check(game.type("screen.class"), "screen.close");
		}
		names.checkCall(client, "client.set_screen", game.type("screen.class"));
	}

	synchronized Map<String, Object> open(Map<String, Object> args) throws InterruptedException {
		String key = Args.text(args, "key");
		String type = Args.text(args, "class");
		boolean close = Args.flag(args, "close");
		Args.exactlyOne("key, class, or close: true", key != null, type != null, close);

		Object[] start = new Object[2]; // the screen before, and the key mapping that was pressed
		Map<String, Object> result = new LinkedHashMap<>();
		Callable<Map<String, Object>> work = () -> {
			Map<String, Object> before = game.statusNow();
			start[0] = game.screen();
			if (key != null) start[1] = keys.press(keys.find(key));
			else if (type != null) show(type);
			else close();
			return before;
		};
		result.put("before", close ? game.act(work) : game.change(work)); // closing is the way out of a screen that is refused
		result.put("after", await(start[0], start[1]));
		screens.changed();
		return result;
	}

	private Map<String, Object> await(Object before, Object pressed) throws InterruptedException {
		long end = System.nanoTime() + limitMs * 1_000_000;
		boolean settled = false;
		try {
			while (true) {
				boolean last = System.nanoTime() > end;
				Map<String, Object> after = game.onMainThread(() -> {
					if (game.screen() != before) return game.statusNow();
					if (last && pressed != null) keys.takeBack(pressed); // in the same task, so it can't open just after the error
					return null;
				});
				if (after != null || last) settled = true;
				if (after != null) return after;
				if (last) {
					throw new BridgeError("NO_SCREEN_OPENED", (pressed != null ? "The key was pressed, but no screen opened"
							: "The same screen is still open") + " after " + limitMs + " ms.");
				}
				Thread.sleep(20);
			}
		} catch (BridgeError e) {
			if (!"GAME_NOT_RESPONDING".equals(e.code())) throw e;
			throw new BridgeError(e.code(), (pressed != null ? "The key was pressed, but is taken back if the game hasn't read it. After that: " : "The game was told to change the screen. After that: ")
					+ e.getMessage());
		} finally {
			if (!settled && pressed != null) game.later(() -> keys.takeBack(pressed)); // a key reported as failed must not work later
		}
	}

	private static BridgeError unsupported(String why) {
		return new BridgeError("UNSUPPORTED_SCREEN", why);
	}

	private void show(String name) {
		Object before = game.screen();
		Object screen = create(name, before);
		try {
			names.call(game.client().getClass(), game.client(), "client.set_screen", screen);
		} catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
			Log.line("open_screen: " + name + ": " + e);
			names.call(game.client().getClass(), game.client(), "client.set_screen", before); // or the game may crash when it draws it
			throw unsupported("The screen failed to open with " + e.getClass().getSimpleName() + ". See the game's log.");
		}
	}

	private Object create(String name, Object parent) {
		String hint = " Try its key mapping, or click the button that opens it.";
		try {
			Class<?> screen = game.type("screen.class");
			Class<?> type = Class.forName(name, false, game.client().getClass().getClassLoader());
			if (!screen.isAssignableFrom(type)) throw unsupported("This class isn't a screen.");
			Constructor<?> withParent = constructor(type, screen);
			Constructor<?> alone = constructor(type);
			if (Modifier.isAbstract(type.getModifiers()) || withParent == null && alone == null) {
				throw unsupported("This screen has no public constructor that takes nothing or a parent screen." + hint);
			}
			return withParent != null ? Names.open(withParent).newInstance(parent) : Names.open(alone).newInstance();
		} catch (ClassNotFoundException e) {
			throw unsupported("There is no class with this name. An inner class is written as Outer$Inner.");
		} catch (InvocationTargetException | LinkageError e) {
			Throwable why = e.getCause() == null ? e : e.getCause();
			Log.line("open_screen: " + name + ": " + why);
			throw unsupported("The screen can't be created: " + why.getClass().getSimpleName() + ". See the game's log." + hint);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static Constructor<?> constructor(Class<?> type, Class<?>... args) {
		try {
			return type.getConstructor(args);
		} catch (NoSuchMethodException e) {
			return null;
		}
	}

	private void close() {
		Object screen = game.screen();
		if (screen == null) throw new BridgeError("NO_SCREEN_OPENED", "There is no screen to close.");
		if (game.asksAboutWorld()) { // some ignore Esc, and others take it as an answer
			names.call(game.client().getClass(), game.client(), "client.set_screen", new Object[] {null});
			return;
		}
		Class<?> type = game.type("screen.class");
		if (names.has("screen.key")) {
			names.call(type, screen, "screen.key", (char) 0, OLD_ESCAPE);
			return;
		}
		if (!(Boolean) names.follow(type, screen, "screen.closes_on_esc")) {
			throw unsupported("This screen ignores Esc. Click one of its buttons instead.");
		}
		names.follow(type, screen, "screen.close");
	}
}

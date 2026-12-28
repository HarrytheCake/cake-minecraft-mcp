package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** The running game, reached through a names file. */
public final class Game {
	private static final long LIMIT_MS = 10_000;

	private final Names names;
	private final Object client;
	private final Method run;
	private final long limitMs;

	public Game(Names names, Object client) {
		this(names, client, LIMIT_MS);
	}

	Game(Names names, Object client, long limitMs) {
		this.names = names;
		this.client = client;
		this.limitMs = limitMs;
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

	/** Runs the work on the game's main thread and waits. Work that is too late is cancelled, never done afterwards. */
	public <T> T onMainThread(Callable<T> work) {
		FutureTask<T> task = new FutureTask<>(work);
		try {
			run.invoke(client, task);
			return task.get(limitMs, TimeUnit.MILLISECONDS);
		} catch (TimeoutException e) {
			task.cancel(false);
			throw new BridgeError("GAME_NOT_RESPONDING", "The game's main thread didn't answer within " + limitMs
					+ " ms. It may be loading or frozen.");
		} catch (ExecutionException | InvocationTargetException e) {
			throw Names.unchecked(e.getCause());
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new BridgeError("GAME_NOT_RESPONDING", "The bridge is closing.");
		}
	}

	public Map<String, Object> status() {
		return onMainThread(this::statusNow);
	}

	/** Only on the main thread. */
	public Map<String, Object> statusNow() {
		Object overlay = names.has("client.overlay") ? names.follow(client, "client.overlay") : null;
		Object level = names.follow(client, "client.level");
		Object screen = names.follow(client, "client.screen");
		String screenName = screen == null ? null : simpleName(screen.getClass());

		Map<String, Object> status = new LinkedHashMap<>();
		status.put("state", state(overlay, level, screenName));
		status.put("screen", screenName);
		status.put("singleplayer", names.follow(client, "client.singleplayer"));
		return status;
	}

	private static String state(Object overlay, Object level, String screen) {
		if (overlay != null) return "starting";
		if (level != null) return "in_world";
		if (screen == null) return "starting";
		return screen.equals("TitleScreen") || screen.equals("GuiMainMenu") ? "title" : "menu";
	}

	/** Class.getSimpleName fails on some generated classes, and is empty for anonymous ones. */
	private static String simpleName(Class<?> type) {
		String name = type.getName();
		name = name.substring(name.lastIndexOf('.') + 1);
		String inner = name.substring(name.lastIndexOf('$') + 1);
		return inner.isEmpty() || Character.isDigit(inner.charAt(0)) ? name : inner;
	}

	public void stop() {
		onMainThread(() -> {
			names.follow(client, "client.stop");
			return null;
		});
	}
}

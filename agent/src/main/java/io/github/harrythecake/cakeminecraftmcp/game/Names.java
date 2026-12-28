package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** The Minecraft names the bridge uses on one version, from names/&lt;version&gt;-&lt;set&gt;.properties. */
public final class Names {
	public static final String MISSING = "NOT_ON_THIS_VERSION";

	private final String version;
	private final Properties names;

	Names(String version, Properties names) {
		this.version = version;
		this.names = names;
	}

	public static Names load(String mcVersion, String set) {
		String file = mcVersion + "-" + set;
		BridgeError missing = new BridgeError(MISSING, "There is no names file for Minecraft " + mcVersion + " with " + set
				+ " names.");
		if (!file.matches("[0-9A-Za-z._-]+")) throw missing;
		try (InputStream in = Names.class.getResourceAsStream("/names/" + file + ".properties")) {
			if (in == null) throw missing;
			Properties names = new Properties();
			names.load(new InputStreamReader(in, StandardCharsets.UTF_8));
			return new Names(mcVersion, names);
		} catch (IOException e) {
			throw missing;
		}
	}

	public boolean has(String key) {
		return names.containsKey(key);
	}

	public String get(String key) {
		String value = names.getProperty(key);
		if (value == null) throw new BridgeError(MISSING, "The names file for Minecraft " + version + " has no " + key + ".");
		return value.trim();
	}

	/** Follows the path stored under the key, for example gui.screen(). Null as soon as one step is null. */
	public Object follow(Object start, String key) {
		Object at = start;
		for (String step : get(key).split("\\.")) {
			if (at == null) return null;
			try {
				at = step(at.getClass(), at, step);
			} catch (BridgeError e) {
				if (!MISSING.equals(e.code())) throw e;
				throw new BridgeError(MISSING, key + " doesn't fit Minecraft " + version + ": " + e.getMessage());
			}
		}
		return at;
	}

	/** The type at the end of the path, by the declared types alone. Throws if a step is missing. Runs nothing of the game. */
	public Class<?> check(Class<?> start, String key) {
		Class<?> at = start;
		for (String step : get(key).split("\\.")) {
			Class<?> next = typeOf(at, step);
			if (next == null) {
				throw new BridgeError(MISSING, key + " doesn't fit Minecraft " + version + ": " + at.getName() + " has no " + step + ".");
			}
			at = next;
		}
		return at;
	}

	private static Class<?> typeOf(Class<?> type, String step) {
		for (Class<?> c = type; c != null; c = c.getSuperclass()) {
			try {
				if (step.endsWith("()")) return c.getDeclaredMethod(step.substring(0, step.length() - 2)).getReturnType();
				return c.getDeclaredField(step).getType();
			} catch (NoSuchMethodException | NoSuchFieldException e) {
				// look in the parent class
			}
		}
		return null;
	}

	/** One step: a field, or a method without arguments written as name(). The target is null for static members. */
	public static Object step(Class<?> type, Object target, String step) {
		boolean method = step.endsWith("()");
		String name = method ? step.substring(0, step.length() - 2) : step;
		for (Class<?> c = type; c != null; c = c.getSuperclass()) {
			try {
				if (method) return open(c.getDeclaredMethod(name)).invoke(target);
				return open(c.getDeclaredField(name)).get(target);
			} catch (NoSuchMethodException | NoSuchFieldException e) {
				// look in the parent class
			} catch (InvocationTargetException e) {
				throw unchecked(e.getCause());
			} catch (IllegalAccessException e) {
				throw new IllegalStateException(e);
			}
		}
		throw new BridgeError(MISSING, type.getName() + " has no " + step + ".");
	}

	public static <T extends AccessibleObject> T open(T member) {
		member.setAccessible(true);
		return member;
	}

	public static RuntimeException unchecked(Throwable t) {
		if (t instanceof Error) throw (Error) t;
		return t instanceof RuntimeException ? (RuntimeException) t : new IllegalStateException(t);
	}
}

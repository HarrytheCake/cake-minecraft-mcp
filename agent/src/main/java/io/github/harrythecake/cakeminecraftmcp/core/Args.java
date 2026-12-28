package io.github.harrythecake.cakeminecraftmcp.core;

import java.util.Map;

/** The arguments of a request. A null counts as left out. */
public final class Args {
	private Args() {}

	public static double number(Map<String, Object> args, String name, Double otherwise) {
		Object value = args.get(name) == null ? otherwise : args.get(name);
		if (value instanceof Number) return ((Number) value).doubleValue();
		throw bad(name + " must be a number.");
	}

	/** Null if left out. */
	public static String text(Map<String, Object> args, String name) {
		Object value = args.get(name);
		if (value == null || value instanceof String && !((String) value).trim().isEmpty()) return (String) value;
		throw bad(name + " must be a text that isn't empty.");
	}

	/** False if left out. */
	public static boolean flag(Map<String, Object> args, String name) {
		Object value = args.get(name);
		if (value == null || value instanceof Boolean) return Boolean.TRUE.equals(value);
		throw bad(name + " must be true or false.");
	}

	public static void exactlyOne(String names, boolean... given) {
		int count = 0;
		for (boolean one : given) if (one) count++;
		if (count != 1) throw bad("Give exactly one of " + names + ".");
	}

	public static BridgeError bad(String message) {
		return new BridgeError("BAD_REQUEST", message);
	}
}

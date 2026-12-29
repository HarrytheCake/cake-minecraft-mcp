package io.github.harrythecake.cakeminecraftmcp.core;

import java.util.List;
import java.util.Map;

/** The arguments of a request. A null counts as left out. */
public final class Args {
	/** Where every world ends. */
	private static final int FARTHEST = 30_000_000;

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

	/** Null if left out. */
	public static int[] block(Map<String, Object> args, String name) {
		Object value = args.get(name);
		if (value == null) return null;
		if (value instanceof List && ((List<?>) value).size() == 3) {
			int[] at = new int[3];
			int i = 0;
			for (Object one : (List<?>) value) {
				if (!(one instanceof Number) || !(Math.abs(((Number) one).doubleValue()) <= FARTHEST) || ((Number) one).doubleValue() % 1 != 0) break;
				at[i++] = ((Number) one).intValue();
			}
			if (i == 3) return at;
		}
		throw bad(name + " must be the position of a block: [x, y, z] in whole numbers.");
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

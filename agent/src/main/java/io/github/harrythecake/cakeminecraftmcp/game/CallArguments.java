package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.Args;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Turns the values of a request into the arguments a method takes. */
final class CallArguments {
	/** Larger whole numbers may have lost their last digits on the way here. */
	private static final double EXACT = 9007199254740992.0;
	private static final Object NO = new Object();

	private final Game game;
	/** Words that stand for an object of the game, which is looked up only if a method takes it. */
	private final Map<String, Supplier<Object>> words;

	CallArguments(Game game, Map<String, Supplier<Object>> words) {
		this.game = game;
		this.words = words;
	}

	/** Null if the method doesn't take these values. */
	Object[] fit(Class<?>[] wanted, List<?> given) {
		if (wanted.length != given.size()) return null;
		Object[] args = new Object[wanted.length];
		for (int i = 0; i < args.length; i++) {
			args[i] = fit(wanted[i], given.get(i));
			if (args[i] == NO) return null;
		}
		return args;
	}

	private Object fit(Class<?> declared, Object value) {
		if (value == null) return declared.isPrimitive() ? NO : null;
		Class<?> wanted = Names.boxed(declared);
		if (value instanceof Boolean) return wanted.isInstance(value) ? value : NO;
		if (value instanceof Number) return number(wanted, ((Number) value).doubleValue());
		if (value instanceof String) return text(wanted, (String) value);
		if (value instanceof List && wanted.isAssignableFrom(game.type("pos.class"))) {
			int[] at = block((List<?>) value);
			if (at != null) return game.pos(at);
		}
		return NO;
	}

	private static int[] block(List<?> value) {
		try {
			return Args.block(Collections.singletonMap("at", value), "at");
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static Object number(Class<?> wanted, double value) {
		if (wanted == Double.class) return value;
		if (wanted == Float.class) return (float) value;
		boolean whole = value % 1 == 0 && Math.abs(value) <= EXACT;
		if (wanted.isAssignableFrom(Integer.class) && !whole) return wanted.isAssignableFrom(Double.class) ? (Object) value : NO; // Object or Number
		if (!whole) return NO;
		long n = (long) value;
		if (wanted == Long.class) return n;
		if (wanted == Byte.class) return n == (byte) n ? (Object) (byte) n : NO;
		if (wanted == Short.class) return n == (short) n ? (Object) (short) n : NO;
		if (!wanted.isAssignableFrom(Integer.class)) return NO;
		return n == (int) n ? (Object) (int) n : wanted == Integer.class ? NO : (Object) n;
	}

	private Object text(Class<?> wanted, String value) {
		if (wanted.isInstance(value)) return value;
		if (wanted == Character.class) return value.length() == 1 ? (Object) value.charAt(0) : NO;
		if (wanted.isEnum()) {
			for (Object one : wanted.getEnumConstants()) if (((Enum<?>) one).name().equalsIgnoreCase(value)) return one;
			return NO;
		}
		Object found = words.containsKey(value) ? words.get(value).get() : null;
		return wanted.isInstance(found) ? found : NO;
	}
}

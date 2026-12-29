package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.Args;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/** The operation call: runs a method or reads a field of a mod, if the author has allowed its class. */
public final class Call {
	private static final long LIMIT_MS = 10_000;
	private static final int MAX_ENTRIES = 50;
	private static final int MAX_TEXT = 2_000;
	private static final int MAX_FRAMES = 8;

	private final Game game;
	private final Names names;
	/** To the server's thread, which can be busy while the client's isn't. */
	private final HandOver handOver = new HandOver();
	/** Without the dot at the end. */
	private final List<String> allowed = new ArrayList<>();
	private final long limitMs;

	public Call(Game game, List<String> allowed) {
		this(game, allowed, LIMIT_MS);
	}

	Call(Game game, List<String> allowed, long limitMs) {
		this.game = game;
		this.names = game.names();
		this.limitMs = limitMs;
		for (String one : allowed) this.allowed.add(one.endsWith(".") ? one.substring(0, one.length() - 1) : one);
	}

	public void addTo(Map<String, Operation> operations) {
		game.needs("call", this::check);
		operations.put("call", args -> {
			Request request = new Request(args);
			game.require("call");
			return request.server ? onServer(request) : game.change(() -> request.run(null));
		});
	}

	/** Throws if this version lacks a name. */
	private void check() {
		Class<?> client = game.client().getClass();
		Class<?> server = game.type("server.class");
		Class<?> level = game.type("level.class");
		names.check(client, "client.player");
		names.check(client, "client.server");
		names.check(client, "client.level");
		names.checkCall(server, "server.run", Runnable.class);
		names.checkCall(server, "server.level", names.check(level, "level.dimension"));
		names.checkCall(server, "server.player", names.check(game.type("player.class"), "entity.uuid"));
		names.checkCall(level, "level.block_entity", game.type("pos.class"));
	}

	/** An empty name never matches, and "a.b" allows a.b.C and a.b$C, but not a.bc. */
	private boolean isAllowed(String type) {
		for (String one : allowed) {
			if (!one.isEmpty() && (type.equals(one) || type.startsWith(one + ".") || type.startsWith(one + "$"))) return true;
		}
		return false;
	}

	private void refuseOthers(String type) {
		if (isAllowed(type)) return;
		throw new BridgeError("CALLS_NOT_ALLOWED", type + " isn't among the classes the author allows. Only the author can add it, with allowed_calls in the profile."
				+ (allowed.isEmpty() ? " It's empty now." : " Allowed now: " + String.join(", ", allowed) + "."));
	}

	/** The world is checked on the main thread. Then the work goes to the server of that same world. */
	private Object onServer(Request request) {
		boolean[] began = {false};
		Object[] of = new Object[1];
		FutureTask<Object> task = new FutureTask<>(() -> {
			synchronized (began) {
				began[0] = true;
			}
			return request.run(of[0]);
		});
		Class<?> type = game.change(() -> {
			of[0] = names.follow(game.client(), "client.server");
			if (of[0] == null) throw noWorld();
			return game.type("server.class");
		});
		try {
			return handOver.run(task, () -> names.call(type, of[0], "server.run", task), limitMs, limitMs);
		} catch (TimeoutException e) {
			synchronized (began) {
				throw new BridgeError("GAME_NOT_RESPONDING", began[0]
						? "The call began but didn't finish within " + limitMs + " ms. It still runs and holds up the world, so look before you repeat it."
						: "The world's thread was busy for " + limitMs + " ms, so the call was taken back.");
			}
		} catch (ExecutionException e) {
			throw Names.unchecked(e.getCause());
		}
	}

	private static BridgeError noWorld() {
		return new BridgeError("NOT_IN_WORLD", "This needs a world. Open one first.");
	}

	private final class Request {
		final boolean server;
		private final String type;
		private final String method;
		/** The parameters behind the method's name, or null. */
		private final List<String> parameters;
		private final String field;
		private final List<?> given;
		private final String onField;
		private final int[] onBlock;

		Request(Map<String, Object> args) {
			type = Args.text(args, "class");
			String called = Args.text(args, "method");
			field = Args.text(args, "field");
			Args.exactlyOne("method and field", called != null, field != null);
			String thread = Args.text(args, "thread");
			if (thread != null && !thread.equals("server") && !thread.equals("client")) throw Args.bad("thread must be server or client.");
			server = !"client".equals(thread);
			Object list = args.get("args");
			if (list != null && !(list instanceof List)) throw Args.bad("args must be a list.");
			given = list == null ? Collections.emptyList() : (List<?>) list;
			if (field != null && !given.isEmpty()) throw Args.bad("A field takes no args. It's only read.");
			parameters = parameters(called);
			method = called == null || parameters == null ? called : called.substring(0, called.indexOf('(')).trim();

			Object on = args.get("on");
			if (on != null && (!(on instanceof Map) || ((Map<?, ?>) on).size() != 1)) throw Args.bad("on must be {\"field\": name} or {\"block_entity\": [x, y, z]}.");
			@SuppressWarnings("unchecked")
			Map<String, Object> target = on == null ? Collections.emptyMap() : (Map<String, Object>) on;
			onField = Args.text(target, "field");
			onBlock = Args.block(target, "block_entity");
			if (on != null && onField == null && onBlock == null) throw Args.bad("on must have a field or a block_entity.");
			if (type == null && onBlock == null) throw Args.bad("Give a class.");

			if (allowed.isEmpty()) refuseOthers(type == null ? "The class of a block entity" : type);
			if (type != null) refuseOthers(type);
		}

		private List<String> parameters(String called) {
			if (called == null) return null;
			int open = called.indexOf('(');
			String name = (open < 0 ? called : called.substring(0, open)).trim();
			boolean isName = !name.isEmpty() && name.chars().allMatch(Character::isJavaIdentifierPart);
			if (!isName || open >= 0 && !called.trim().endsWith(")")) throw Args.bad("method must be a name, or a name with the types of its parameters: name(int,java.lang.String).");
			if (open < 0) return null;
			String inside = called.trim().substring(called.trim().indexOf('(') + 1, called.trim().length() - 1).replaceAll("\\s", "");
			return inside.isEmpty() ? Collections.emptyList() : Arrays.asList(inside.split(","));
		}

		/** On the thread that was asked for. The server is null on the client's. */
		Map<String, Object> run(Object serverNow) throws Exception {
			Class<?> named = type == null ? null : load(type);
			Object target = target(named, serverNow);
			Class<?> start = target == null ? named : target.getClass();
			try {
				if (field != null) {
					Field found = Call.this.field(start, field);
					return result(Names.open(found).get(instance(found, target)));
				}
				CallArguments words = new CallArguments(game, words(serverNow));
				Object[][] args = new Object[1][];
				Method found = Call.this.method(start, words, args, this);
				return result(Names.open(found).invoke(instance(found, target), args[0]));
			} catch (InvocationTargetException e) {
				throw failed(e.getCause());
			} catch (LinkageError e) { // its class can't start
				throw failed(e.getCause() == null ? e : e.getCause());
			}
		}

		private Class<?> load(String name) {
			try {
				return Class.forName(name, false, game.client().getClass().getClassLoader());
			} catch (ClassNotFoundException e) {
				throw new BridgeError("NO_SUCH_CLASS", "There is no class " + name + ". An inner class is written as Outer$Inner.");
			} catch (LinkageError e) {
				throw failed(e);
			}
		}

		private Object target(Class<?> named, Object serverNow) throws IllegalAccessException {
			if (onField != null) {
				Field found = Call.this.field(named, onField);
				if (!Modifier.isStatic(found.getModifiers())) throw new BridgeError("NO_OBJECT", onField + " isn't static, so it belongs to an object itself.");
				Object value;
				try {
					value = Names.open(found).get(null);
				} catch (LinkageError e) {
					throw failed(e.getCause() == null ? e : e.getCause());
				}
				if (value == null) throw new BridgeError("NO_OBJECT", onField + " is null now.");
				return value;
			}
			if (onBlock == null) return null;
			Object level = level(serverNow);
			if (level == null) throw noWorld();
			Object found = names.call(game.type("level.class"), level, "level.block_entity", game.pos(onBlock));
			if (found == null) throw new BridgeError("NO_BLOCK_ENTITY", "There is no block entity at " + Arrays.toString(onBlock) + ".");
			if (named != null && !named.isInstance(found)) {
				throw new BridgeError("NO_OBJECT", "The block entity there is a " + found.getClass().getName() + ", not a " + named.getName() + ".");
			}
			return found;
		}
	}

	private Object level(Object server) {
		Object shown = names.follow(game.client(), "client.level");
		if (server == null || shown == null) return shown;
		return names.call(game.type("server.class"), server, "server.level", names.follow(game.type("level.class"), shown, "level.dimension"));
	}

	private Map<String, Supplier<Object>> words(Object server) {
		Map<String, Supplier<Object>> words = new HashMap<>();
		words.put("level", () -> level(server));
		words.put("server", () -> names.follow(game.client(), "client.server"));
		words.put("player", () -> {
			Object shown = names.follow(game.client(), "client.player");
			if (server == null || shown == null) return shown;
			return names.call(game.type("server.class"), server, "server.player", names.follow(game.type("player.class"), shown, "entity.uuid"));
		});
		return words;
	}

	private static Object instance(Member member, Object target) {
		if (Modifier.isStatic(member.getModifiers())) return null;
		if (target == null) {
			throw new BridgeError("NO_OBJECT", member.getName() + " isn't static, so it needs an object: a static field that holds one, or a block entity.");
		}
		return target;
	}

	/** The class itself, its parents, then every interface. */
	private static Set<Class<?>> family(Class<?> type) {
		Set<Class<?>> all = new LinkedHashSet<>();
		for (Class<?> c = type; c != null; c = c.getSuperclass()) all.add(c);
		for (Class<?> c : new ArrayList<>(all)) interfaces(c, all);
		return all;
	}

	private static void interfaces(Class<?> type, Set<Class<?>> all) {
		for (Class<?> one : type.getInterfaces()) if (all.add(one)) interfaces(one, all);
	}

	private Field field(Class<?> type, String name) {
		Set<String> known = new TreeSet<>();
		for (Class<?> c : family(type)) {
			for (Field f : c.getDeclaredFields()) {
				if (f.isSynthetic()) continue;
				if (f.getName().equals(name)) {
					refuseOthers(c.getName());
					return f;
				}
				if (isAllowed(c.getName())) known.add(f.getName());
			}
		}
		throw new BridgeError("NO_SUCH_FIELD", type.getName() + " has no field " + name + ". Similar ones: " + Similar.to(name, known) + ".");
	}

	private Method method(Class<?> type, CallArguments words, Object[][] args, Request request) {
		List<Method> fitting = new ArrayList<>();
		Set<String> sameName = new TreeSet<>();
		Set<String> known = new TreeSet<>();
		Set<String> seen = new LinkedHashSet<>(); // a parent's version of a method that was overridden
		for (Class<?> c : family(type)) {
			for (Method m : c.getDeclaredMethods()) {
				if (m.isSynthetic()) continue; // the compiler's own
				String signature = signature(m);
				if (!seen.add(signature)) continue;
				if (isAllowed(c.getName())) known.add(signature);
				if (!m.getName().equals(request.method)) continue;
				sameName.add(signature);
				if (request.parameters != null && !signature.equals(request.method + "(" + String.join(",", request.parameters) + ")")) continue;
				Object[] fit = words.fit(m.getParameterTypes(), request.given);
				if (fit == null) continue;
				fitting.add(m);
				args[0] = fit;
			}
			for (Method m : c.getDeclaredMethods()) if (m.isSynthetic() && leadsToAnother(m, c)) seen.add(signature(m));
		}
		if (fitting.isEmpty()) {
			throw new BridgeError("NO_SUCH_METHOD", sameName.isEmpty()
					? type.getName() + " has no method " + request.method + ". Similar ones: " + Similar.to(request.method, known) + "."
					: "No " + request.method + " of " + type.getName() + " takes these args. There is " + String.join(", ", sameName) + ".");
		}
		if (fitting.size() > 1) {
			List<String> all = new ArrayList<>();
			for (Method m : fitting) all.add(signature(m));
			throw new BridgeError("SEVERAL_METHODS", "These take the args: " + String.join(", ", all) + ". Give one of them as method, with its parameters.");
		}
		Method found = fitting.get(0);
		refuseOthers(found.getDeclaringClass().getName());
		for (Class<?> c : family(type)) { // the object's own class decides what runs, also if only the compiler wrote it there
			if (c == found.getDeclaringClass()) break;
			for (Method m : c.getDeclaredMethods()) if (signature(m).equals(signature(found))) refuseOthers(c.getName());
		}
		return found;
	}

	/**
	 * For handle(T) of a parent, the compiler gives a class with handle(String) a second method handle(Object) that calls it. So
	 * the parent's never runs. The other kind of such methods only makes a parent's method public.
	 */
	private static boolean leadsToAnother(Method made, Class<?> in) {
		for (Class<?> c = in; c != null; c = c.getSuperclass()) {
			for (Method m : c.getDeclaredMethods()) {
				if (!m.isSynthetic() && m.getName().equals(made.getName()) && !signature(m).equals(signature(made)) && narrower(m.getParameterTypes(), made.getParameterTypes())) return true;
			}
		}
		return false;
	}

	private static boolean narrower(Class<?>[] these, Class<?>[] those) {
		if (these.length != those.length) return false;
		for (int i = 0; i < these.length; i++) if (!those[i].isAssignableFrom(these[i])) return false;
		return true;
	}

	private static String signature(Method m) {
		List<String> types = new ArrayList<>();
		for (Class<?> type : m.getParameterTypes()) types.add(type.getTypeName());
		return m.getName() + "(" + String.join(",", types) + ")";
	}

	private static BridgeError failed(Throwable why) {
		StringBuilder text = new StringBuilder("It threw ").append(cut(why.toString()));
		StackTraceElement[] stack = why.getStackTrace();
		for (int i = 0; i < Math.min(MAX_FRAMES, stack.length); i++) text.append("\n\tat ").append(stack[i]);
		return new BridgeError("CALL_FAILED", text.toString());
	}

	/** Made on the thread of the call, because the object may change afterwards. */
	private static Map<String, Object> result(Object value) {
		try {
			return shown(value);
		} catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) { // another thread may change it
			Map<String, Object> result = new LinkedHashMap<>();
			result.put("value", "(the call worked, but reading its result fails with " + e.getClass().getSimpleName() + ")");
			result.put("type", value.getClass().getName());
			return result;
		}
	}

	private static Map<String, Object> shown(Object value) {
		Map<String, Object> result = new LinkedHashMap<>();
		Object shown = value;
		int count = -1;
		if (value instanceof Map) {
			Map<String, Object> some = new LinkedHashMap<>();
			count = ((Map<?, ?>) value).size();
			for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
				if (some.size() == MAX_ENTRIES) break;
				some.put(text(e.getKey()), text(e.getValue()));
			}
			shown = some;
		} else if (value instanceof Collection) {
			List<String> some = new ArrayList<>();
			count = ((Collection<?>) value).size();
			for (Object one : (Collection<?>) value) {
				if (some.size() == MAX_ENTRIES) break;
				some.add(text(one));
			}
			shown = some;
		} else if (value != null && value.getClass().isArray()) {
			List<String> some = new ArrayList<>();
			count = Array.getLength(value);
			for (int i = 0; i < Math.min(MAX_ENTRIES, count); i++) some.add(text(Array.get(value, i)));
			shown = some;
		} else if (value != null && !(value instanceof Boolean) && !isPlainNumber(value)) {
			shown = text(value);
		}
		result.put("value", shown);
		result.put("type", value == null ? null : value.getClass().getName());
		if (count >= 0) result.put("count", count);
		return result;
	}

	/** One that JSON can hold. */
	private static boolean isPlainNumber(Object value) {
		return value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte
				|| (value instanceof Double || value instanceof Float) && !Double.isNaN(((Number) value).doubleValue()) && !Double.isInfinite(((Number) value).doubleValue());
	}

	private static String text(Object value) {
		try {
			return cut(String.valueOf(value));
		} catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
			return "(the call worked, but the text of its result fails with " + e.getClass().getSimpleName() + ")";
		}
	}

	private static String cut(String text) {
		return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) + "\u2026" : text;
	}
}

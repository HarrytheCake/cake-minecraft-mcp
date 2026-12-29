package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.invoke.MethodType;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The Minecraft names the bridge uses on one version, from names/&lt;version&gt;-&lt;set&gt;.properties. A release without a file
 * of its own uses the one that releases.properties names for it.
 */
public final class Names {
	public static final String MISSING = "NOT_ON_THIS_VERSION";

	/** Class → step → its member. A screen can ask for the same few many thousand times. */
	private static final ClassValue<Map<String, Optional<Member>>> MEMBERS = new ClassValue<Map<String, Optional<Member>>>() {
		@Override
		protected Map<String, Optional<Member>> computeValue(Class<?> type) {
			return new ConcurrentHashMap<>();
		}
	};

	private final String version;
	private final Properties names;

	Names(String version, Properties names) {
		this.version = version;
		this.names = names;
	}

	public static Names load(String mcVersion, String set) {
		Properties names = null;
		if ((mcVersion + set).matches("[0-9A-Za-z._-]+")) {
			names = read("/names/" + mcVersion + "-" + set + ".properties");
			if (names == null) names = read("/names/" + read("/releases.properties").getProperty(mcVersion, mcVersion).trim() + "-" + set + ".properties");
		}
		if (names == null) {
			throw new BridgeError(MISSING, "There is no names file for Minecraft " + mcVersion + " with " + set + " names.");
		}
		return new Names(mcVersion, names);
	}

	private static Properties read(String resource) {
		try (InputStream in = Names.class.getResourceAsStream(resource)) {
			if (in == null) return null;
			Properties read = new Properties();
			read.load(new InputStreamReader(in, StandardCharsets.UTF_8));
			return read;
		} catch (IOException e) {
			return null;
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
		return start == null ? null : follow(start.getClass(), start, key);
	}

	/** The same for a member of this class or interface: a mod's subclass may have its own with the same name. */
	public Object follow(Class<?> type, Object start, String key) {
		String path = get(key);
		try {
			return path(type, start, path);
		} catch (BridgeError e) {
			throw explained(key, e);
		}
	}

	private BridgeError explained(String key, BridgeError e) {
		return MISSING.equals(e.code()) ? new BridgeError(MISSING, key + " doesn't fit Minecraft " + version + ": " + e.getMessage()) : e;
	}

	/** Each step is looked up in the declared type of the one before. Only the first may be static, with a null start. */
	static Object path(Class<?> type, Object start, String path) {
		Object at = start;
		Class<?> declared = type;
		boolean first = true;
		for (String step : path.split("\\.")) {
			if (at == null && !first) return null;
			first = false;
			at = step(declared, at, step);
			declared = typeOf(find(declared, step));
		}
		return at;
	}

	/** The type at the end of the path, by the declared types alone. Throws if a step is missing. Runs nothing of the game. */
	public Class<?> check(Class<?> start, String key) {
		return end(start, key, get(key));
	}

	private Class<?> end(Class<?> start, String key, String path) {
		Class<?> at = start;
		for (String step : path.split("\\.")) {
			Member member = find(at, step);
			if (member == null) throw explained(key, missing(at, step));
			at = typeOf(member);
		}
		return at;
	}

	private static Class<?> typeOf(Member member) {
		return member instanceof Method ? ((Method) member).getReturnType() : ((Field) member).getType();
	}

	private static BridgeError missing(Class<?> type, String step) {
		return new BridgeError(MISSING, type.getName() + " has no " + step + ".");
	}

	/** A field, or a method without arguments written as name(). Null if there is none. */
	private static Member find(Class<?> type, String step) {
		return MEMBERS.get(type).computeIfAbsent(step, s -> Optional.ofNullable(search(type, s))).orElse(null);
	}

	private static Member search(Class<?> type, String step) {
		String method = step.endsWith("()") ? step.substring(0, step.length() - 2) : null;
		for (Class<?> c = type; c != null; c = c.getSuperclass()) {
			try {
				return method == null ? c.getDeclaredField(step) : c.getDeclaredMethod(method);
			} catch (NoSuchMethodException | NoSuchFieldException e) {
				// look in the parent class
			}
		}
		try {
			return method == null ? null : type.getMethod(method); // from an interface
		} catch (NoSuchMethodException e) {
			return null;
		}
	}

	/** One step: a field, or a method without arguments written as name(). The target is null for static members. */
	public static Object step(Class<?> type, Object target, String step) {
		Member member = find(type, step);
		if (member == null) throw missing(type, step);
		try {
			return member instanceof Method ? open((Method) member).invoke(target) : open((Field) member).get(target);
		} catch (InvocationTargetException e) {
			throw unchecked(e.getCause());
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Calls the method stored under the key, which takes these arguments. A path before its name leads to its object. */
	public Object call(Class<?> type, Object target, String key, Object... args) {
		Object owner = owner(key) == null ? target : path(type, target, owner(key));
		Class<?>[] types = new Class<?>[args.length];
		for (int i = 0; i < args.length; i++) types[i] = args[i] == null ? null : args[i].getClass();
		try {
			return method(type, key, types).invoke(owner, args);
		} catch (InvocationTargetException e) {
			throw unchecked(e.getCause());
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The words under the key, which name what a call takes on this version, or the usual ones. */
	public String[] words(String key, String usual) {
		return (has(key) ? get(key) : usual).split(",");
	}

	/** The part before the last dot, or null. */
	private String owner(String key) {
		String name = get(key);
		return name.indexOf('.') < 0 ? null : name.substring(0, name.lastIndexOf('.'));
	}

	/** Throws if the class has no such method for arguments of these types. */
	public void checkCall(Class<?> type, String key, Class<?>... args) {
		method(type, key, args);
	}

	private Method method(Class<?> type, String key, Class<?>... args) {
		String path = get(key);
		String name = path.substring(path.lastIndexOf('.') + 1);
		Class<?> owner = owner(key) == null ? type : end(type, key, owner(key));
		for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
			for (Method m : c.getDeclaredMethods()) {
				if (m.getName().equals(name) && takes(m.getParameterTypes(), args)) return open(m);
			}
		}
		throw explained(key, missing(owner, name + " for these arguments"));
	}

	/** A null among the given types stands for the argument null. */
	private static boolean takes(Class<?>[] wanted, Class<?>[] given) {
		if (wanted.length != given.length) return false;
		for (int i = 0; i < wanted.length; i++) {
			if (given[i] == null ? wanted[i].isPrimitive() : !boxed(wanted[i]).isAssignableFrom(boxed(given[i]))) return false;
		}
		return true;
	}

	/** Integer for int, and so on. Every other class stays. */
	static Class<?> boxed(Class<?> type) {
		return type.isPrimitive() ? MethodType.methodType(type).wrap().returnType() : type;
	}

	/** Changes the field stored under the key. */
	public void set(Class<?> type, Object target, String key, Object value) {
		String name = get(key);
		Member field = find(type, name);
		if (!(field instanceof Field)) throw explained(key, missing(type, name));
		try {
			open((Field) field).set(target, value);
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Sets the field stored under the key, or calls the method with this name, as setYRot. */
	void put(Class<?> type, Object target, String key, Object value) {
		if (find(type, get(key)) instanceof Field) set(type, target, key, value);
		else call(type, target, key, value);
	}

	/** Throws if {@link #put} would find neither. */
	void checkPut(Class<?> type, String key, Class<?> value) {
		Member field = find(type, get(key));
		if (field == null || !takes(new Class<?>[] {typeOf(field)}, new Class<?>[] {value})) checkCall(type, key, value);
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

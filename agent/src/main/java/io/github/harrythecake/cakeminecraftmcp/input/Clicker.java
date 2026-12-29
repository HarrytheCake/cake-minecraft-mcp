package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.game.Names;
import java.lang.reflect.InvocationTargetException;
import java.nio.IntBuffer;

/** Clicks, scrolls and types in the game's own window through its input library, without touching the real mouse. Main thread only. */
public abstract class Clicker {
	/** GLFW's own modifier bits. */
	public static final int SHIFT = 1;
	public static final int CTRL = 2;

	/**
	 * The library the game has loaded: one that is merely in the class path says nothing. A mod can load a second one, for
	 * example SDL for controllers, so GLFW counts first if the game gave it its callbacks. Then the newest.
	 */
	static Clicker find(Hooks hooks) {
		ClassLoader glfw = hooks.loader(InputTransformer.GLFW);
		ClassLoader sdl = hooks.loader(InputTransformer.SDL_EVENTS);
		ClassLoader lwjgl2 = hooks.loader(InputTransformer.MOUSE);
		if (glfw != null && !hooks.callbacks.isEmpty()) return new GlfwClicker(glfw, hooks);
		if (sdl != null) return new SdlClicker(sdl, hooks);
		if (glfw != null) return new GlfwClicker(glfw, hooks);
		if (lwjgl2 != null) return new Lwjgl2Clicker(lwjgl2, hooks);
		throw new BridgeError("NO_WINDOW", "The game hasn't loaded an input library the bridge knows (SDL, GLFW or LWJGL 2) yet.");
	}

	/** Looks for the library at each use until it has a window. The bridge starts before the game has loaded it. */
	public static Clicker of(Hooks hooks) {
		return new Clicker() {
			private volatile Clicker used;

			private Clicker now() {
				return used == null ? find(hooks) : used;
			}

			@Override
			public int[] windowSize() {
				Clicker now = now();
				int[] size = now.windowSize();
				used = now;
				return size;
			}

			@Override
			public void click(double x, double y, int button) {
				now().click(x, y, button);
			}

			@Override
			public void click(double x, double y, int button, int modifiers) {
				now().click(x, y, button, modifiers);
			}

			@Override
			public void scroll(double x, double y, double amount) {
				now().scroll(x, y, amount);
			}

			@Override
			public void type(String text) {
				now().type(text);
			}

			@Override
			public void key(int key, int modifiers) {
				now().key(key, modifiers);
			}

			@Override
			public void release() {
				now().release();
			}

			@Override
			public boolean pending() {
				return now().pending();
			}

			@Override
			public boolean cancel() {
				return now().cancel();
			}
		};
	}

	/** Width and height in window pixels; 0 and 0 if minimised. */
	public abstract int[] windowSize();

	/** Presses and releases a button: 0 left, 1 right, 2 middle. The position counts from the top left. */
	public abstract void click(double x, double y, int button);

	/** The same with modifier keys held down until {@link #release}: {@link #SHIFT} and {@link #CTRL} added up. */
	public void click(double x, double y, int button, int modifiers) {
		if (modifiers != 0) throw new BridgeError(Names.MISSING, "Clicks with Shift or Ctrl work only from Minecraft 1.13 to 26.2.");
		click(x, y, button);
	}

	/** Turns the wheel over a point by whole notches; more than 0 is up. */
	public void scroll(double x, double y, double amount) {
		throw notYet("scroll");
	}

	/** Types the text into whatever has the focus. */
	public void type(String text) {
		throw notYet("type");
	}

	/** Presses and releases a key, by GLFW's code. The modifier keys stay down until {@link #release}. */
	public void key(int key, int modifiers) {
		throw notYet("press keys");
	}

	private static BridgeError notYet(String what) {
		return new BridgeError(Names.MISSING, "The bridge can " + what + " only from Minecraft 1.13 to 26.2.");
	}

	/** Lets go of the modifier keys. Main thread, once the game has read the click. */
	public void release() {}

	/** True while the game hasn't read the last click yet. */
	public boolean pending() {
		return false;
	}

	/** Withdraws a click the game hasn't read. False if it may still happen. Any thread. */
	public boolean cancel() {
		return false;
	}

	/** Calls a public method whose parameter types are exactly those of the arguments. A null target means static. */
	static Object call(ClassLoader loader, String type, Object target, String method, Object... args) {
		try {
			Class<?>[] types = new Class<?>[args.length];
			for (int i = 0; i < args.length; i++) types[i] = parameterType(args[i]);
			return Names.open(Class.forName(type, true, loader).getMethod(method, types)).invoke(target, args);
		} catch (InvocationTargetException e) {
			throw Names.unchecked(e.getCause());
		} catch (ReflectiveOperationException e) {
			throw new BridgeError(Names.MISSING, "The game's input library has no " + type + "." + method + ".");
		}
	}

	private static Class<?> parameterType(Object arg) {
		if (arg instanceof String) return CharSequence.class; // LWJGL takes text that way
		if (arg instanceof IntBuffer) return IntBuffer.class;
		if (arg instanceof Long) return long.class;
		if (arg instanceof Integer) return int.class;
		if (arg instanceof Byte) return byte.class;
		if (arg instanceof Float) return float.class;
		if (arg instanceof Double) return double.class;
		if (arg instanceof Boolean) return boolean.class;
		return arg.getClass();
	}
}

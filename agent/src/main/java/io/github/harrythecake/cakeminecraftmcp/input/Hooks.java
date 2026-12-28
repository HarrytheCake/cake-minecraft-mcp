package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.Log;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * What the changed input libraries call. They may not see the agent's classes, so they fetch this through the system
 * class loader, which always holds the agent, and only use types of Java itself: an Object[] with the method's name and
 * arguments goes in. The system properties would be simpler, but code that stores them all fails on a value that isn't text.
 */
public final class Hooks implements Function<Object[], Object> {
	/** Null: the libraries behave as if they weren't changed. */
	public static volatile Function<Object[], Object> installed;

	private static final int GLFW_FOCUSED = 0x20001;
	private static final int GLFW_FOCUS_ON_SHOW = 0x2000C;
	private static final int GLFW_CURSOR = 0x33001;
	private static final int GLFW_CURSOR_NORMAL = 0x34001;
	private static final int GLFW_CURSOR_DISABLED = 0x34003;
	private static final int SW_SHOWNOACTIVATE = 4;

	/** The last callback the game gave GLFW, by method name: {method name, window, callback}. */
	final Map<String, Object[]> callbacks = new ConcurrentHashMap<>();
	/** The input libraries the game has loaded: class → its loader. */
	private final Map<String, ClassLoader> loaded = new ConcurrentHashMap<>();
	/** Clicks for LWJGL 2: {button, pressed, x, y}, y from the bottom. */
	private final Queue<int[]> events = new ArrayDeque<>();
	/** LWJGL 2: the window that is about to be replaced was the active one. */
	private boolean wasActive;

	final boolean quietStart;
	final boolean ignoreInput;

	/** The options of the session, see there. */
	public Hooks(boolean quietStart, boolean ignoreInput) {
		this.quietStart = quietStart;
		this.ignoreInput = ignoreInput;
	}

	public void install() {
		installed = this;
	}

	void loaded(String type, ClassLoader loader) {
		if (loader != null) loaded.put(type, loader);
	}

	/** Null if the game hasn't loaded this class. */
	ClassLoader loader(String type) {
		return loaded.get(type);
	}

	void addClick(int button, int x, int y) {
		synchronized (events) {
			events.add(new int[] {button, 1, x, y});
			events.add(new int[] {button, 0, x, y});
		}
	}

	boolean hasEvents() {
		synchronized (events) {
			return !events.isEmpty();
		}
	}

	/** False if the game has read the press: then it must get the release too. */
	boolean cancelClick() {
		synchronized (events) {
			int[] next = events.peek();
			if (next == null || next[1] == 0) return false;
			events.clear();
			return true;
		}
	}

	@Override
	public Object apply(Object[] call) {
		try {
			switch ((String) call[0]) {
				case "glfwSetCursorPosCallback":
				case "glfwSetMouseButtonCallback":
					callbacks.put((String) call[0], call);
					return null;
				case "glfwDestroyWindow":
					callbacks.values().removeIf(c -> c[1].equals(call[1]));
					return null;
				case "nglfwCreateWindow":
					call(InputTransformer.GLFW, "org.lwjgl.glfw.GLFW", "glfwWindowHint", GLFW_FOCUSED, 0);
					if (knowsFocusOnShow()) call(InputTransformer.GLFW, "org.lwjgl.glfw.GLFW", "glfwWindowHint", GLFW_FOCUS_ON_SHOW, 0);
					return null;
				case "nSDL_CreateWindow":
				case "SDL_CreateWindowWithProperties":
					call(InputTransformer.SDL_VIDEO, "org.lwjgl.sdl.SDLHints", "SDL_SetHint", "SDL_WINDOW_ACTIVATE_WHEN_SHOWN", "0");
					return null;
				case "destroyWindow": // LWJGL 2 makes a new window for full screen
					wasActive = (Boolean) call(InputTransformer.WINDOWS_DISPLAY, "org.lwjgl.opengl.Display", "isActive");
					return null;
				case "showWindow":
					return wasActive ? call[2] : SW_SHOWNOACTIVATE;
				case "setForegroundWindow":
				case "grabFocus":
					return wasActive ? null : Boolean.TRUE;
				case "glfwSetInputMode":
					boolean captures = (Integer) call[2] == GLFW_CURSOR && (Integer) call[3] == GLFW_CURSOR_DISABLED;
					return captures ? GLFW_CURSOR_NORMAL : call[3];
				case "next":
					synchronized (events) {
						return events.poll();
					}
				default:
					return null;
			}
		} catch (RuntimeException | LinkageError e) { // never break the game's input
			Log.line("input: " + e);
			return call[0].equals("glfwSetInputMode") || call[0].equals("showWindow") ? call[call.length - 1] : null;
		}
	}

	/** A static method of the library that was loaded together with this class. */
	private Object call(String loadedWith, String type, String method, Object... args) {
		return Clicker.call(loader(loadedWith), type, null, method, args);
	}

	/** LWJGL 3.1.6, for Minecraft 1.13, doesn't, and its GLFW answers with an error the game would see. */
	private boolean knowsFocusOnShow() {
		try {
			Class.forName("org.lwjgl.glfw.GLFW", true, loader(InputTransformer.GLFW)).getField("GLFW_FOCUS_ON_SHOW");
			return true;
		} catch (ReflectiveOperationException e) {
			return false;
		}
	}
}

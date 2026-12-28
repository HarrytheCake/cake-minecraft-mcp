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

	private static final int GLFW_CURSOR = 0x33001;
	private static final int GLFW_CURSOR_NORMAL = 0x34001;
	private static final int GLFW_CURSOR_DISABLED = 0x34003;

	/** The last callback the game gave GLFW, by method name: {method name, window, callback}. */
	final Map<String, Object[]> callbacks = new ConcurrentHashMap<>();
	/** The input libraries the game has loaded: class → its loader. */
	private final Map<String, ClassLoader> loaded = new ConcurrentHashMap<>();
	/** Clicks for LWJGL 2: {button, pressed, x, y}, y from the bottom. */
	private final Queue<int[]> events = new ArrayDeque<>();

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
		} catch (RuntimeException e) { // never break the game's input
			Log.line("input: " + e);
			return call[0].equals("glfwSetInputMode") ? call[3] : null;
		}
	}
}

package io.github.harrythecake.mcdevbridge.input;

import io.github.harrythecake.mcdevbridge.core.Log;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Function;

/**
 * What the changed input libraries call. They may not see the agent's classes, so they fetch this from the system
 * properties and only use types of Java itself: an Object[] with the method's name and arguments goes in.
 */
public final class Hooks implements Function<Object[], Object> {
	public static final String KEY = "mcdevbridge.hook";

	private static final int GLFW_CURSOR = 0x33001;
	private static final int GLFW_CURSOR_NORMAL = 0x34001;
	private static final int GLFW_CURSOR_DISABLED = 0x34003;

	/** The last callback the game gave GLFW, by method name: {method name, window, callback}. */
	final Map<String, Object[]> callbacks = new ConcurrentHashMap<>();
	/** Clicks for LWJGL 2: {button, pressed, x, y}, y from the bottom. */
	final Queue<int[]> events = new ConcurrentLinkedQueue<>();

	public void install() {
		System.getProperties().put(KEY, this);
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
					return events.poll();
				default:
					return null;
			}
		} catch (RuntimeException e) { // never break the game's input
			Log.line("input: " + e);
			return call[0].equals("glfwSetInputMode") ? call[3] : null;
		}
	}
}

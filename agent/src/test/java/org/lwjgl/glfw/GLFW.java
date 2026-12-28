package org.lwjgl.glfw;

import java.nio.DoubleBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Stand-in with the signatures of LWJGL 3.3. */
public class GLFW {
	public static final int GLFW_FOCUS_ON_SHOW = 0x2000C;
	public static final List<String> CALLS = new ArrayList<>();

	public static void glfwWindowHint(int hint, int value) {
		CALLS.add("hint " + Integer.toHexString(hint) + " " + value);
	}

	public static long nglfwCreateWindow(int width, int height, long title, long monitor, long share) {
		CALLS.add("create " + width + "x" + height);
		return 7;
	}

	public static long glfwCreateWindow(int width, int height, CharSequence title, long monitor, long share) {
		return nglfwCreateWindow(width, height, 1, monitor, share);
	}

	public static void glfwDestroyWindow(long window) {
		CALLS.add("destroy " + window);
		REGISTERED.keySet().removeIf(key -> key.endsWith(" " + window));
	}

	private static final List<Object> MEMORY = new ArrayList<>();
	/** What the real library calls: kind and window → address of the callback. */
	public static final Map<String, Long> REGISTERED = new HashMap<>();

	static Object at(long address) {
		return address == 0 ? null : MEMORY.get((int) address - 1);
	}

	private static long address(Object callback) {
		if (callback == null) return 0;
		MEMORY.add(callback);
		return MEMORY.size();
	}

	private static long register(String kind, long window, long callback) {
		CALLS.add(kind + " callback " + window);
		Long previous = REGISTERED.put(kind + " " + window, callback);
		return previous == null ? 0 : previous;
	}

	public static long nglfwSetCursorPosCallback(long window, long callback) {
		return register("cursor", window, callback);
	}

	public static long nglfwSetMouseButtonCallback(long window, long callback) {
		return register("button", window, callback);
	}

	public static long nglfwSetScrollCallback(long window, long callback) {
		return register("scroll", window, callback);
	}

	public static long nglfwSetKeyCallback(long window, long callback) {
		return register("key", window, callback);
	}

	public static long nglfwSetCharCallback(long window, long callback) {
		return register("char", window, callback);
	}

	public static long nglfwSetCharModsCallback(long window, long callback) {
		return register("mods", window, callback);
	}

	public static GLFWCursorPosCallback glfwSetCursorPosCallback(long window, GLFWCursorPosCallbackI callback) {
		return GLFWCursorPosCallback.createSafe(nglfwSetCursorPosCallback(window, address(callback)));
	}

	public static GLFWMouseButtonCallback glfwSetMouseButtonCallback(long window, GLFWMouseButtonCallbackI callback) {
		nglfwSetMouseButtonCallback(window, address(callback));
		return null;
	}

	public static void glfwSetScrollCallback(long window, GLFWScrollCallbackI callback) {
		nglfwSetScrollCallback(window, address(callback));
	}

	public static void glfwSetKeyCallback(long window, GLFWKeyCallbackI callback) {
		nglfwSetKeyCallback(window, address(callback));
	}

	public static void glfwSetCharCallback(long window, GLFWCharCallbackI callback) {
		nglfwSetCharCallback(window, address(callback));
	}

	public static void glfwSetCharModsCallback(long window, GLFWCharModsCallbackI callback) {
		nglfwSetCharModsCallback(window, address(callback));
	}

	/** The key that is held down on the real keyboard. */
	public static int pressed = 32;

	public static int glfwGetKey(long window, int key) {
		return key == pressed ? 1 : 0;
	}

	public static int glfwGetMouseButton(long window, int button) {
		return 1;
	}

	public static void glfwGetCursorPos(long window, DoubleBuffer x, DoubleBuffer y) {
		x.put(0, 400);
		y.put(0, 300);
	}

	public static void glfwGetCursorPos(long window, double[] x, double[] y) {
		x[0] = 400;
		y[0] = 300;
	}

	public static void glfwSetInputMode(long window, int mode, int value) {
		CALLS.add("mode " + Integer.toHexString(mode) + " " + Integer.toHexString(value));
	}

	public static void glfwSetCursorPos(long window, double x, double y) {
		CALLS.add("warp " + x + " " + y);
	}

	public static void glfwGetWindowSize(long window, int[] width, int[] height) {
		width[0] = window == 7 ? 854 : -1;
		height[0] = 480;
	}
}

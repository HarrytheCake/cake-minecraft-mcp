package org.lwjgl.glfw;

import java.util.ArrayList;
import java.util.List;

/** Stand-in with the signatures of LWJGL 3.3. */
public class GLFW {
	public static final List<String> CALLS = new ArrayList<>();

	public static GLFWCursorPosCallback glfwSetCursorPosCallback(long window, GLFWCursorPosCallbackI callback) {
		CALLS.add("cursor callback " + window);
		return null;
	}

	public static GLFWMouseButtonCallback glfwSetMouseButtonCallback(long window, GLFWMouseButtonCallbackI callback) {
		CALLS.add("button callback " + window);
		return null;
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

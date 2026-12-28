package org.lwjgl.glfw;

public abstract class GLFWCursorPosCallback implements GLFWCursorPosCallbackI {
	/** Wraps what isn't one already, as LWJGL does. */
	static GLFWCursorPosCallback createSafe(long address) {
		GLFWCursorPosCallbackI callback = (GLFWCursorPosCallbackI) GLFW.at(address);
		if (callback == null || callback instanceof GLFWCursorPosCallback) return (GLFWCursorPosCallback) callback;
		return new GLFWCursorPosCallback() {
			@Override
			public void invoke(long window, double x, double y) {
				callback.invoke(window, x, y);
			}
		};
	}
}

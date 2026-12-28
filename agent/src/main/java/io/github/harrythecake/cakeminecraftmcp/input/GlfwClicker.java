package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;

/** Minecraft 1.13 to 26.2: calls the callbacks the game gave GLFW. */
final class GlfwClicker extends Clicker {
	private static final String PACKAGE = "org.lwjgl.glfw.";

	private final ClassLoader game;
	private final Hooks hooks;

	GlfwClicker(ClassLoader game, Hooks hooks) {
		this.game = game;
		this.hooks = hooks;
	}

	private Object[] callback(String name) {
		Object[] call = hooks.callbacks.get(name);
		if (call == null || call[2] == null) throw new BridgeError("NO_WINDOW", "The game hasn't set up its mouse yet.");
		return call;
	}

	@Override
	public int[] windowSize() {
		int[] width = new int[1];
		int[] height = new int[1];
		call(game, PACKAGE + "GLFW", null, "glfwGetWindowSize", callback("glfwSetCursorPosCallback")[1], width, height);
		return new int[] {width[0], height[0]};
	}

	@Override
	public void click(double x, double y, int button) {
		click(x, y, button, 0);
	}

	@Override
	public void click(double x, double y, int button, int modifiers) {
		Object[] move = callback("glfwSetCursorPosCallback");
		Object[] press = callback("glfwSetMouseButtonCallback");
		hooks.pointAt(x, y);
		hooks.hold(modifiers);
		call(game, PACKAGE + "GLFWCursorPosCallbackI", move[2], "invoke", move[1], x, y);
		call(game, PACKAGE + "GLFWMouseButtonCallbackI", press[2], "invoke", press[1], button, 1, modifiers);
		call(game, PACKAGE + "GLFWMouseButtonCallbackI", press[2], "invoke", press[1], button, 0, modifiers);
	}

	@Override
	public void release() {
		hooks.hold(0);
	}
}

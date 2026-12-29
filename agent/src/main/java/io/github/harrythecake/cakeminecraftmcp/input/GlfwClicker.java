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
		if (call == null || call[2] == null) throw new BridgeError("NO_WINDOW", "The game hasn't set up its mouse and keyboard yet.");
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
	public void scroll(double x, double y, double amount) {
		Object[] move = callback("glfwSetCursorPosCallback");
		Object[] wheel = callback("glfwSetScrollCallback");
		hooks.pointAt(x, y);
		call(game, PACKAGE + "GLFWCursorPosCallbackI", move[2], "invoke", move[1], x, y);
		for (int i = 0; i < Math.abs(amount); i++) { // as a real wheel does it: the hotbar, for one, moves by one slot for each event
			call(game, PACKAGE + "GLFWScrollCallbackI", wheel[2], "invoke", wheel[1], 0.0, Math.signum(amount));
		}
	}

	@Override
	public void type(String text) {
		boolean mods = hooks.callbacks.containsKey("glfwSetCharModsCallback"); // the game sets one of the two
		Object[] typed = callback(mods ? "glfwSetCharModsCallback" : "glfwSetCharCallback");
		for (int codePoint : text.codePoints().toArray()) {
			if (mods) call(game, PACKAGE + "GLFWCharModsCallbackI", typed[2], "invoke", typed[1], codePoint, 0);
			else call(game, PACKAGE + "GLFWCharCallbackI", typed[2], "invoke", typed[1], codePoint);
		}
	}

	@Override
	public void key(int key, int modifiers) {
		Object[] press = callback("glfwSetKeyCallback");
		hooks.hold(modifiers);
		for (int action = 1; action >= 0; action--) {
			call(game, PACKAGE + "GLFWKeyCallbackI", press[2], "invoke", press[1], key, 0, action, modifiers);
		}
	}

	@Override
	public void release() {
		hooks.hold(0);
	}
}

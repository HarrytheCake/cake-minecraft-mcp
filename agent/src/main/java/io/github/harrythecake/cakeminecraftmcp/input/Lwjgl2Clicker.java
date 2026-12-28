package io.github.harrythecake.cakeminecraftmcp.input;

/** Minecraft 1.12: the game asks for the next mouse event, and the changed library hands it ours first. */
final class Lwjgl2Clicker extends Clicker {
	private static final String DISPLAY = "org.lwjgl.opengl.Display";

	private final ClassLoader game;
	private final Hooks hooks;

	Lwjgl2Clicker(ClassLoader game, Hooks hooks) {
		this.game = game;
		this.hooks = hooks;
	}

	@Override
	public int[] windowSize() {
		if (!(Boolean) call(game, DISPLAY, null, "isVisible")) return new int[] {0, 0};
		return new int[] {(Integer) call(game, DISPLAY, null, "getWidth"), (Integer) call(game, DISPLAY, null, "getHeight")};
	}

	@Override
	public void click(double x, double y, int button) {
		hooks.addClick(button, (int) x, windowSize()[1] - 1 - (int) y);
	}

	@Override
	public boolean pending() {
		return hooks.hasEvents();
	}

	@Override
	public boolean cancel() {
		return hooks.cancelClick();
	}
}

package io.github.harrythecake.mcdevbridge.input;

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
		int fromBottom = windowSize()[1] - 1 - (int) y;
		hooks.events.add(new int[] {button, 1, (int) x, fromBottom});
		hooks.events.add(new int[] {button, 0, (int) x, fromBottom});
	}

	@Override
	public boolean pending() {
		return !hooks.events.isEmpty();
	}
}

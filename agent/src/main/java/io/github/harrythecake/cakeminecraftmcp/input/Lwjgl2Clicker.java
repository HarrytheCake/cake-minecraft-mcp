package io.github.harrythecake.cakeminecraftmcp.input;

/** Minecraft 1.12: the game asks for the next mouse or key event, and the changed library hands it ours first. */
final class Lwjgl2Clicker extends Clicker {
	private static final String DISPLAY = "org.lwjgl.opengl.Display";
	private static final int NOTCH = 120;
	private static final int ENTER = 257;
	private static final int TAB = 258;
	private static final int BACKSPACE = 259;
	private static final int FIRST_NAMED = 256;
	/** GLFW's codes from escape to end → LWJGL 2's. */
	private static final int[] NAMED = {1, 28, 15, 14, 0, 211, 205, 203, 208, 200, 201, 209, 199, 207};
	/** By the place on the keyboard. */
	private static final int[] LETTERS = {30, 48, 46, 32, 18, 33, 34, 35, 23, 36, 37, 38, 50, 49, 24, 25, 16, 19, 31, 20, 22, 47, 17, 45, 21, 44};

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

	/** Y counts from the bottom. */
	private int bottom(double y) {
		return windowSize()[1] - 1 - (int) y;
	}

	@Override
	public void click(double x, double y, int button, int modifiers) {
		hooks.hold(modifiers);
		hooks.addClick(button, (int) x, bottom(y));
	}

	@Override
	public void scroll(double x, double y, double amount) {
		hooks.addWheel((int) x, bottom(y), amount > 0 ? NOTCH : -NOTCH, (int) Math.abs(amount));
	}

	@Override
	public void type(String text) {
		for (char c : text.toCharArray()) hooks.addKey(0, c, true); // the game takes a character without a key as text
	}

	@Override
	public void key(int key, int modifiers) {
		hooks.hold(modifiers);
		char character = key == ENTER ? '\r' : key == TAB ? '\t' : key == BACKSPACE ? '\b' : 0;
		hooks.addKey(code(key), character, true);
		hooks.addKey(code(key), character, false);
	}

	private static int code(int key) {
		if (key >= FIRST_NAMED) return NAMED[key - FIRST_NAMED];
		if (key == ' ') return 57;
		if (key >= 'A') return LETTERS[key - 'A'];
		return key == '0' ? 11 : key - '1' + 2;
	}

	@Override
	public void release() {
		hooks.hold(0);
	}

	@Override
	public boolean pending() {
		return hooks.hasEvents();
	}

	@Override
	public boolean cancel() {
		return hooks.cancelEvents();
	}
}

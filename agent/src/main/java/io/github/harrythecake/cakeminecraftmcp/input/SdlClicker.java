package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Queue;

/** Minecraft 26.3 and newer: puts events in SDL's own queue, for this window only. */
final class SdlClicker extends Clicker {
	private static final String PACKAGE = "org.lwjgl.sdl.";
	static final String EVENT = PACKAGE + "SDL_Event";
	/** The device of the bridge's own input while the real input is ignored, or the time of a text, which has no device. */
	private static final int OURS = 0x63616B65;
	private static final int KEY_DOWN = 768;
	private static final int KEY_UP = 769;
	private static final int TEXT_EDITING = 770;
	private static final int TEXT_INPUT = 771;
	private static final int TEXT_CANDIDATES = 775;
	private static final int MOTION = 1024;
	private static final int BUTTON_DOWN = 1025;
	private static final int BUTTON_UP = 1026;
	private static final int WHEEL = 1027;
	private static final long MINIMISED = 0x40;
	private static final byte[] BUTTONS = {1, 3, 2}; // SDL: left 1, middle 2, right 3
	/** GLFW's codes from escape to end → where the key is on the keyboard, and SDL's code of it. */
	private static final int[] PLACES = {41, 40, 43, 42, 0, 76, 79, 80, 81, 82, 75, 78, 74, 77};
	private static final int[] CODES = {27, 13, 9, 8, 0, 127};
	private static final int FIRST_NAMED = 256;
	private static final int CODE_FROM_PLACE = 0x40000000;
	private static final int KEPT_TEXTS = 16;

	private final ClassLoader game;
	private final Hooks hooks;
	private long window;
	/** The kinds of the last input, which the game hasn't read as long as the queue has one of them. */
	private int first = BUTTON_DOWN;
	private int last = BUTTON_UP;
	/** SDL gets only the address of a text, so it must stay in memory until the game has read it. */
	private final Queue<ByteBuffer> texts = new ArrayDeque<>();

	SdlClicker(ClassLoader game, Hooks hooks) {
		this.game = game;
		this.hooks = hooks;
	}

	/** True for a key, text, mouse or wheel event that isn't the bridge's. */
	static boolean isRealInput(ClassLoader game, Object event) {
		int kind = (Integer) call(game, EVENT, event, "type");
		if (kind == TEXT_EDITING || kind == TEXT_CANDIDATES) return true;
		if ((kind < KEY_DOWN || kind > TEXT_INPUT) && (kind < MOTION || kind > WHEEL)) return false;
		Object data = data(game, event, kind);
		if (kind == TEXT_INPUT) return (Long) call(game, dataType(kind), data, "timestamp") != OURS;
		return (Integer) call(game, dataType(kind), data, "which") != OURS;
	}

	private static String dataType(int kind) {
		switch (kind) {
			case KEY_DOWN: case KEY_UP: return PACKAGE + "SDL_KeyboardEvent";
			case TEXT_INPUT: return PACKAGE + "SDL_TextInputEvent";
			case MOTION: return PACKAGE + "SDL_MouseMotionEvent";
			case WHEEL: return PACKAGE + "SDL_MouseWheelEvent";
			default: return PACKAGE + "SDL_MouseButtonEvent";
		}
	}

	private static Object data(ClassLoader game, Object event, int kind) {
		switch (kind) {
			case KEY_DOWN: case KEY_UP: return call(game, EVENT, event, "key");
			case TEXT_INPUT: return call(game, EVENT, event, "text");
			case MOTION: return call(game, EVENT, event, "motion");
			case WHEEL: return call(game, EVENT, event, "wheel");
			default: return call(game, EVENT, event, "button");
		}
	}

	private long window() {
		if (window == 0) {
			Object windows = call(game, PACKAGE + "SDLVideo", null, "SDL_GetWindows");
			if (windows != null) window = (Long) call(game, "org.lwjgl.PointerBuffer", windows, "get", 0);
			if (window == 0) throw new BridgeError("NO_WINDOW", "The game has no window yet.");
		}
		return window;
	}

	@Override
	public int[] windowSize() {
		long flags = (Long) call(game, PACKAGE + "SDLVideo", null, "SDL_GetWindowFlags", window());
		if ((flags & MINIMISED) != 0) return new int[] {0, 0};
		IntBuffer width = oneInt();
		IntBuffer height = oneInt();
		call(game, PACKAGE + "SDLVideo", null, "SDL_GetWindowSize", window(), width, height);
		return new int[] {width.get(0), height.get(0)};
	}

	private static IntBuffer oneInt() {
		return ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).asIntBuffer();
	}

	@Override
	public void click(double x, double y, int button, int modifiers) {
		waitFor(BUTTON_DOWN, BUTTON_UP);
		hooks.pointAt(x, y);
		hooks.hold(modifiers);
		move(x, y);
		press(BUTTON_DOWN, x, y, button);
		press(BUTTON_UP, x, y, button);
	}

	@Override
	public void scroll(double x, double y, double amount) {
		waitFor(WHEEL, WHEEL);
		hooks.pointAt(x, y);
		move(x, y);
		int notch = amount > 0 ? 1 : -1;
		for (int i = 0; i < Math.abs(amount); i++) {
			push(WHEEL, (type, data) -> {
				call(game, type, data, "x", 0f);
				call(game, type, data, "y", (float) notch);
				call(game, type, data, "mouse_x", (float) x);
				call(game, type, data, "mouse_y", (float) y);
				call(game, type, data, "integer_x", 0);
				call(game, type, data, "integer_y", notch);
			});
		}
	}

	@Override
	public void type(String text) {
		waitFor(TEXT_INPUT, TEXT_INPUT);
		byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
		ByteBuffer utf8 = ByteBuffer.allocateDirect(bytes.length + 1); // the last byte is 0
		utf8.put(bytes);
		((Buffer) utf8).rewind();
		texts.add(utf8);
		if (texts.size() > KEPT_TEXTS) texts.remove();
		push(TEXT_INPUT, (type, data) -> call(game, type, data, "text", utf8));
	}

	@Override
	public void key(int key, int modifiers) {
		waitFor(KEY_DOWN, KEY_UP);
		hooks.hold(modifiers);
		for (int kind = KEY_DOWN; kind <= KEY_UP; kind++) {
			boolean down = kind == KEY_DOWN;
			push(kind, (type, data) -> {
				call(game, type, data, "scancode", place(key));
				call(game, type, data, "key", code(key));
				call(game, type, data, "mod", Hooks.sdlModifiers(modifiers));
				call(game, type, data, "down", down);
			});
		}
	}

	/** SDL's scancode: letters, then the digits with 0 at the end. */
	private static int place(int key) {
		if (key >= FIRST_NAMED) return PLACES[key - FIRST_NAMED];
		if (key == ' ') return 44;
		if (key >= 'A') return key - 'A' + 4;
		return key == '0' ? 39 : key - '1' + 30;
	}

	private static int code(int key) {
		if (key < FIRST_NAMED) return Character.toLowerCase(key);
		int index = key - FIRST_NAMED;
		return index < CODES.length ? CODES[index] : CODE_FROM_PLACE | place(key);
	}

	private void move(double x, double y) {
		push(MOTION, (type, data) -> {
			call(game, type, data, "x", (float) x);
			call(game, type, data, "y", (float) y);
		});
	}

	private void press(int kind, double x, double y, int button) {
		push(kind, (type, data) -> {
			call(game, type, data, "button", BUTTONS[button]);
			call(game, type, data, "down", kind == BUTTON_DOWN);
			call(game, type, data, "clicks", (byte) 1);
			call(game, type, data, "x", (float) x);
			call(game, type, data, "y", (float) y);
		});
	}

	private void waitFor(int first, int last) {
		this.first = first;
		this.last = last;
	}

	private interface Filler {
		void fill(String type, Object data);
	}

	private void push(int kind, Filler rest) {
		Object event = call(game, EVENT, null, "calloc");
		try {
			String type = dataType(kind);
			Object data = data(game, event, kind);
			call(game, type, data, "type", kind);
			call(game, type, data, "windowID", call(game, PACKAGE + "SDLVideo", null, "SDL_GetWindowID", window()));
			if (hooks.ignoreInput) {
				if (kind == TEXT_INPUT) call(game, type, data, "timestamp", (long) OURS);
				else call(game, type, data, "which", OURS);
			}
			rest.fill(type, data);
			if (!(Boolean) call(game, PACKAGE + "SDLEvents", null, "SDL_PushEvent", event)) {
				// a press without its release would hold it down; the game hasn't read it, because we are on its thread
				if (kind == BUTTON_UP || kind == KEY_UP) call(game, PACKAGE + "SDLEvents", null, "SDL_FlushEvent", kind - 1);
				throw new BridgeError("CLICK_REFUSED", "The game's event queue refused the input. It may be full, or a mod filters it.");
			}
		} finally {
			call(game, EVENT, event, "free");
		}
	}

	@Override
	public void release() {
		hooks.hold(0);
	}

	@Override
	public boolean pending() {
		return (Boolean) call(game, PACKAGE + "SDLEvents", null, "SDL_HasEvents", first, last);
	}
}

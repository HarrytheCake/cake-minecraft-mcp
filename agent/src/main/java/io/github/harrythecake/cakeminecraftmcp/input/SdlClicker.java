package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/** Minecraft 26.3 and newer: puts events in SDL's own queue, for this window only. */
final class SdlClicker extends Clicker {
	private static final String PACKAGE = "org.lwjgl.sdl.";
	static final String EVENT = PACKAGE + "SDL_Event";
	/** The mouse of the bridge's own clicks while the real input is ignored. */
	private static final int OUR_MOUSE = 0x63616B65;
	private static final int KEY_DOWN = 768;
	private static final int TEXT_INPUT = 771;
	private static final int TEXT_CANDIDATES = 775;
	private static final int MOTION = 1024;
	private static final int BUTTON_DOWN = 1025;
	private static final int BUTTON_UP = 1026;
	private static final int WHEEL = 1027;
	private static final long MINIMISED = 0x40;
	private static final byte[] BUTTONS = {1, 3, 2}; // SDL: left 1, middle 2, right 3

	private final ClassLoader game;
	private final Hooks hooks;
	private long window;

	SdlClicker(ClassLoader game, Hooks hooks) {
		this.game = game;
		this.hooks = hooks;
	}

	/** True for a key, text, mouse or wheel event that isn't the bridge's. */
	static boolean isRealInput(ClassLoader game, Object event) {
		int kind = (Integer) call(game, EVENT, event, "type");
		if (kind >= KEY_DOWN && kind <= TEXT_INPUT || kind == TEXT_CANDIDATES || kind == WHEEL) return true;
		if (kind < MOTION || kind > BUTTON_UP) return false;
		return (Integer) call(game, dataType(kind), data(game, event, kind), "which") != OUR_MOUSE;
	}

	private static String dataType(int kind) {
		return PACKAGE + (kind == MOTION ? "SDL_MouseMotionEvent" : "SDL_MouseButtonEvent");
	}

	private static Object data(ClassLoader game, Object event, int kind) {
		return call(game, EVENT, event, kind == MOTION ? "motion" : "button");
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
	public void click(double x, double y, int button) {
		hooks.pointAt(x, y);
		push(MOTION, x, y, button);
		push(BUTTON_DOWN, x, y, button);
		push(BUTTON_UP, x, y, button);
	}

	private void push(int kind, double x, double y, int button) {
		Object event = call(game, EVENT, null, "calloc");
		try {
			String type = dataType(kind);
			Object data = data(game, event, kind);
			call(game, type, data, "type", kind);
			call(game, type, data, "windowID", call(game, PACKAGE + "SDLVideo", null, "SDL_GetWindowID", window()));
			if (hooks.ignoreInput) call(game, type, data, "which", OUR_MOUSE);
			if (kind != MOTION) {
				call(game, type, data, "button", BUTTONS[button]);
				call(game, type, data, "down", kind == BUTTON_DOWN);
				call(game, type, data, "clicks", (byte) 1);
			}
			call(game, type, data, "x", (float) x);
			call(game, type, data, "y", (float) y);
			if (!(Boolean) call(game, PACKAGE + "SDLEvents", null, "SDL_PushEvent", event)) {
				// a press without its release would hold the button down; the game hasn't read it, because we are on its thread
				if (kind == BUTTON_UP) call(game, PACKAGE + "SDLEvents", null, "SDL_FlushEvent", BUTTON_DOWN);
				throw new BridgeError("CLICK_REFUSED", "The game's event queue refused the click. It may be full, or a mod filters it.");
			}
		} finally {
			call(game, EVENT, event, "free");
		}
	}

	@Override
	public boolean pending() {
		return (Boolean) call(game, PACKAGE + "SDLEvents", null, "SDL_HasEvents", BUTTON_DOWN, BUTTON_UP);
	}
}

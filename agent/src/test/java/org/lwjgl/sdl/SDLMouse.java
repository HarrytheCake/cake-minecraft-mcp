package org.lwjgl.sdl;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

public class SDLMouse {
	public static final List<String> CALLS = new ArrayList<>();

	/** The left button is down at 400, 300. */
	public static int SDL_GetMouseState(FloatBuffer x, FloatBuffer y) {
		x.put(0, 400);
		y.put(0, 300);
		return 1;
	}

	public static int SDL_GetGlobalMouseState(FloatBuffer x, FloatBuffer y) {
		return SDL_GetMouseState(x, y);
	}

	public static int SDL_GetRelativeMouseState(FloatBuffer x, FloatBuffer y) {
		return SDL_GetMouseState(x, y);
	}

	public static boolean SDL_SetWindowRelativeMouseMode(long window, boolean enabled) {
		CALLS.add("relative " + enabled);
		return true;
	}

	public static void SDL_WarpMouseInWindow(long window, float x, float y) {
		CALLS.add("warp " + x + " " + y);
	}
}

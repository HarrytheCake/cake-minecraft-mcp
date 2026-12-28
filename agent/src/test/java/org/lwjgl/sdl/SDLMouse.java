package org.lwjgl.sdl;

import java.util.ArrayList;
import java.util.List;

public class SDLMouse {
	public static final List<String> CALLS = new ArrayList<>();

	public static boolean SDL_SetWindowRelativeMouseMode(long window, boolean enabled) {
		CALLS.add("relative " + enabled);
		return true;
	}

	public static void SDL_WarpMouseInWindow(long window, float x, float y) {
		CALLS.add("warp " + x + " " + y);
	}
}

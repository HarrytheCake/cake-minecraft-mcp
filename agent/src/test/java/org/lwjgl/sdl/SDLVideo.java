package org.lwjgl.sdl;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import org.lwjgl.PointerBuffer;

public class SDLVideo {
	public static final List<String> CALLS = new ArrayList<>();
	public static long flags;

	public static long nSDL_CreateWindow(long title, int width, int height, long flags) {
		CALLS.add("create " + width + "x" + height);
		return 90;
	}

	public static long SDL_CreateWindow(CharSequence title, int width, int height, long flags) {
		return nSDL_CreateWindow(1, width, height, flags);
	}

	public static long SDL_CreateWindowWithProperties(int properties) {
		CALLS.add("create with " + properties);
		return 91;
	}

	public static PointerBuffer SDL_GetWindows() {
		return new PointerBuffer();
	}

	public static int SDL_GetWindowID(long window) {
		return (int) window + 1000;
	}

	public static long SDL_GetWindowFlags(long window) {
		return flags;
	}

	public static boolean SDL_GetWindowSize(long window, IntBuffer width, IntBuffer height) {
		if (!width.isDirect() || !height.isDirect()) throw new IllegalArgumentException("LWJGL needs direct buffers");
		width.put(0, 854);
		height.put(0, 480);
		return true;
	}
}

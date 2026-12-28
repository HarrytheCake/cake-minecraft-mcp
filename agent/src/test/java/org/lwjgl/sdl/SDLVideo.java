package org.lwjgl.sdl;

import java.nio.IntBuffer;
import org.lwjgl.PointerBuffer;

public class SDLVideo {
	public static long flags;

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

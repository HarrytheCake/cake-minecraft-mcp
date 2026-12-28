package org.lwjgl.sdl;

import java.nio.ByteBuffer;

/** Every key is down. */
public class SDLKeyboard {
	public static ByteBuffer SDL_GetKeyboardState() {
		ByteBuffer keys = ByteBuffer.allocateDirect(512);
		for (int i = 0; i < 512; i++) keys.put(i, (byte) 1);
		return keys;
	}

	public static short SDL_GetModState() {
		return 3;
	}
}

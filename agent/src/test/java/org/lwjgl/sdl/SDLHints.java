package org.lwjgl.sdl;

public class SDLHints {
	public static boolean SDL_SetHint(CharSequence name, CharSequence value) {
		SDLVideo.CALLS.add(name + "=" + value);
		return true;
	}
}

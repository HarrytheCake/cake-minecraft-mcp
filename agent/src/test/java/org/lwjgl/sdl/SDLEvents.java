package org.lwjgl.sdl;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

public class SDLEvents {
	public static final List<String> CALLS = new ArrayList<>();
	/** Not read by the game yet. */
	public static final Queue<Integer> QUEUE = new ArrayDeque<>();

	public static boolean SDL_PushEvent(SDL_Event event) {
		CALLS.add(event.toString());
		QUEUE.add(event.type);
		return true;
	}

	public static boolean SDL_HasEvents(int first, int last) {
		return QUEUE.stream().anyMatch(t -> t >= first && t <= last);
	}
}

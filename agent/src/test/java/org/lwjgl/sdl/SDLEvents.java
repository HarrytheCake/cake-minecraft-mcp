package org.lwjgl.sdl;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

public class SDLEvents {
	public static final List<String> CALLS = new ArrayList<>();
	/** Not read by the game yet. */
	public static final Queue<Integer> QUEUE = new ArrayDeque<>();

	/** The type of event it refuses, as a filter or a full queue does. */
	public static int refused;

	public static void SDL_FlushEvent(int type) {
		QUEUE.removeIf(t -> t == type);
	}

	public static boolean SDL_PushEvent(SDL_Event event) {
		if (event.type == refused) return false;
		CALLS.add(event.toString());
		QUEUE.add(event.type);
		return true;
	}

	public static boolean SDL_HasEvents(int first, int last) {
		return QUEUE.stream().anyMatch(t -> t >= first && t <= last);
	}
}

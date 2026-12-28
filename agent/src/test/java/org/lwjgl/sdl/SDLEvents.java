package org.lwjgl.sdl;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

public class SDLEvents {
	public static final List<String> CALLS = new ArrayList<>();
	/** Not read by the game yet: type and mouse. */
	public static final Queue<int[]> QUEUE = new ArrayDeque<>();

	/** The type of event it refuses, as a filter or a full queue does. */
	public static int refused;

	public static void SDL_FlushEvent(int type) {
		QUEUE.removeIf(e -> e[0] == type);
	}

	public static boolean SDL_PushEvent(SDL_Event event) {
		if (event.type == refused) return false;
		CALLS.add(event.toString());
		QUEUE.add(new int[] {event.type, event.which});
		return true;
	}

	public static boolean SDL_HasEvents(int first, int last) {
		return QUEUE.stream().anyMatch(e -> e[0] >= first && e[0] <= last);
	}

	public static boolean nSDL_PollEvent(long address) {
		int[] next = QUEUE.poll();
		if (next == null) return false;
		SDL_Event event = SDL_Event.at(address);
		event.type = next[0];
		event.which = next[1];
		return true;
	}

	public static boolean SDL_PollEvent(SDL_Event event) {
		return nSDL_PollEvent(event.address());
	}
}

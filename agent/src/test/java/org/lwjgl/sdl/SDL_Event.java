package org.lwjgl.sdl;

import java.util.HashMap;
import java.util.Map;

/** A union in C: type and which are shared by all kinds. */
public class SDL_Event {
	public static int open;
	private static final Map<Long, SDL_Event> MEMORY = new HashMap<>();
	int type;
	int which;
	private final SDL_MouseMotionEvent motion = new SDL_MouseMotionEvent(this);
	private final SDL_MouseButtonEvent button = new SDL_MouseButtonEvent(this);
	private final SDL_MouseWheelEvent wheel = new SDL_MouseWheelEvent(this);
	private final SDL_KeyboardEvent key = new SDL_KeyboardEvent(this);
	private final SDL_TextInputEvent text = new SDL_TextInputEvent(this);

	public static SDL_Event calloc() {
		open++;
		SDL_Event event = new SDL_Event();
		MEMORY.put(event.address(), event);
		return event;
	}

	static SDL_Event at(long address) {
		return MEMORY.get(address);
	}

	public long address() {
		return System.identityHashCode(this);
	}

	public int type() {
		return type;
	}

	public SDL_MouseMotionEvent motion() {
		return motion;
	}

	public SDL_MouseButtonEvent button() {
		return button;
	}

	public SDL_MouseWheelEvent wheel() {
		return wheel;
	}

	public SDL_KeyboardEvent key() {
		return key;
	}

	public SDL_TextInputEvent text() {
		return text;
	}

	public void free() {
		open--;
	}

	@Override
	public String toString() {
		switch (type) {
			case 768: case 769: return key.text;
			case 771: return text.text;
			case 1024: return motion.text;
			case 1027: return wheel.text;
			default: return button.text;
		}
	}
}

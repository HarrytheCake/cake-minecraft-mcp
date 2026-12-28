package org.lwjgl.sdl;

/** A union in C: type is shared by all kinds. */
public class SDL_Event {
	public static int open;
	int type;
	private final SDL_MouseMotionEvent motion = new SDL_MouseMotionEvent(this);
	private final SDL_MouseButtonEvent button = new SDL_MouseButtonEvent(this);

	public static SDL_Event calloc() {
		open++;
		return new SDL_Event();
	}

	public SDL_MouseMotionEvent motion() {
		return motion;
	}

	public SDL_MouseButtonEvent button() {
		return button;
	}

	public void free() {
		open--;
	}

	@Override
	public String toString() {
		return type == 1024 ? motion.text : button.text;
	}
}

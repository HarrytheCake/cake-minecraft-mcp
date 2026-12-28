package org.lwjgl.sdl;

public class SDL_MouseMotionEvent {
	private final SDL_Event event;
	String text = "move";

	SDL_MouseMotionEvent(SDL_Event event) {
		this.event = event;
	}

	public SDL_MouseMotionEvent type(int type) {
		event.type = type;
		return this;
	}

	public SDL_MouseMotionEvent which(int mouse) {
		event.which = mouse;
		return this;
	}

	public int which() {
		return event.which;
	}

	public SDL_MouseMotionEvent windowID(int id) {
		text += " window " + id;
		return this;
	}

	public SDL_MouseMotionEvent x(float x) {
		text += " x " + x;
		return this;
	}

	public SDL_MouseMotionEvent y(float y) {
		text += " y " + y;
		return this;
	}
}

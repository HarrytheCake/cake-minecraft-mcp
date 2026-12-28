package org.lwjgl.sdl;

public class SDL_MouseButtonEvent {
	private final SDL_Event event;
	String text = "";

	SDL_MouseButtonEvent(SDL_Event event) {
		this.event = event;
	}

	public SDL_MouseButtonEvent type(int type) {
		event.type = type;
		text = type + text;
		return this;
	}

	public SDL_MouseButtonEvent which(int mouse) {
		event.which = mouse;
		return this;
	}

	public int which() {
		return event.which;
	}

	public SDL_MouseButtonEvent windowID(int id) {
		text += " window " + id;
		return this;
	}

	public SDL_MouseButtonEvent button(byte button) {
		text += " button " + button;
		return this;
	}

	public SDL_MouseButtonEvent down(boolean down) {
		text += " down " + down;
		return this;
	}

	public SDL_MouseButtonEvent clicks(byte clicks) {
		text += " clicks " + clicks;
		return this;
	}

	public SDL_MouseButtonEvent x(float x) {
		text += " x " + x;
		return this;
	}

	public SDL_MouseButtonEvent y(float y) {
		text += " y " + y;
		return this;
	}
}

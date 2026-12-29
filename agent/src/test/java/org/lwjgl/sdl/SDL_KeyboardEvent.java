package org.lwjgl.sdl;

public class SDL_KeyboardEvent {
	private final SDL_Event event;
	String text = "";

	SDL_KeyboardEvent(SDL_Event event) {
		this.event = event;
	}

	public SDL_KeyboardEvent type(int type) {
		event.type = type;
		text = type + "";
		return this;
	}

	public SDL_KeyboardEvent windowID(int id) {
		text += " window " + id;
		return this;
	}

	public SDL_KeyboardEvent scancode(int scancode) {
		text += " scancode " + scancode;
		return this;
	}

	public SDL_KeyboardEvent key(int key) {
		text += " key " + key;
		return this;
	}

	public SDL_KeyboardEvent mod(short mod) {
		text += " mod " + mod;
		return this;
	}

	public SDL_KeyboardEvent down(boolean down) {
		text += " down " + down;
		return this;
	}

	public SDL_KeyboardEvent which(int device) {
		event.which = device;
		return this;
	}

	public int which() {
		return event.which;
	}
}

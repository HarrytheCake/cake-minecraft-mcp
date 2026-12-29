package org.lwjgl.sdl;

public class SDL_MouseWheelEvent {
	private final SDL_Event event;
	String text = "";

	SDL_MouseWheelEvent(SDL_Event event) {
		this.event = event;
	}

	public SDL_MouseWheelEvent type(int type) {
		event.type = type;
		text = type + "";
		return this;
	}

	public SDL_MouseWheelEvent windowID(int id) {
		text += " window " + id;
		return this;
	}

	public SDL_MouseWheelEvent x(float x) {
		text += " x " + x;
		return this;
	}

	public SDL_MouseWheelEvent y(float y) {
		text += " y " + y;
		return this;
	}

	public SDL_MouseWheelEvent mouse_x(float mouse_x) {
		text += " mouse_x " + mouse_x;
		return this;
	}

	public SDL_MouseWheelEvent mouse_y(float mouse_y) {
		text += " mouse_y " + mouse_y;
		return this;
	}

	public SDL_MouseWheelEvent integer_x(int integer_x) {
		text += " integer_x " + integer_x;
		return this;
	}

	public SDL_MouseWheelEvent integer_y(int integer_y) {
		text += " integer_y " + integer_y;
		return this;
	}

	public SDL_MouseWheelEvent which(int device) {
		event.which = device;
		return this;
	}

	public int which() {
		return event.which;
	}
}

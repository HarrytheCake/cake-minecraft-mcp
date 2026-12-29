package org.lwjgl.sdl;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

public class SDL_TextInputEvent {
	private final SDL_Event event;
	String text = "";

	SDL_TextInputEvent(SDL_Event event) {
		this.event = event;
	}

	public SDL_TextInputEvent type(int type) {
		event.type = type;
		text = type + "";
		return this;
	}

	public SDL_TextInputEvent windowID(int id) {
		text += " window " + id;
		return this;
	}

	/** This kind of event has no device. SDL sets the time only if it's 0. */
	public SDL_TextInputEvent timestamp(long time) {
		event.which = (int) time;
		return this;
	}

	public long timestamp() {
		return event.which;
	}

	/** SDL keeps the address, so the text must stay where it is. */
	public SDL_TextInputEvent text(ByteBuffer utf8) {
		if (!utf8.isDirect() || utf8.get(utf8.limit() - 1) != 0) throw new IllegalArgumentException("LWJGL needs a direct buffer with a 0 at the end");
		byte[] bytes = new byte[utf8.remaining() - 1];
		utf8.duplicate().get(bytes);
		text += " text " + new String(bytes, StandardCharsets.UTF_8);
		return this;
	}
}

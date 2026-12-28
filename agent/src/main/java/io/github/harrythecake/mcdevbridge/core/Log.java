package io.github.harrythecake.mcdevbridge.core;

/** The bridge's lines in the game's output. Never log the token. */
public final class Log {
	private Log() {}

	public static void line(String text) {
		System.err.println("[mc-dev-bridge] " + text);
	}
}

package io.github.harrythecake.cakeminecraftmcp.core;

/** The bridge's lines in the game's output. Never log the token. */
public final class Log {
	private Log() {}

	public static void line(String text) {
		System.err.println("[cake-minecraft-mcp] " + text);
	}
}

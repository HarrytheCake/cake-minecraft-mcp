package io.github.harrythecake.cakeminecraftmcp.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The private folder shared with the server that started this game. */
public final class Session {
	public static final int PROTOCOL = 1;

	public final Path folder;
	public final String gameId;
	public final String token;
	public final String mcVersion;
	public final String names;
	/** New game windows don't come to the front. */
	public final boolean quietStart;
	/** The game ignores the real mouse and keyboard. */
	public final boolean ignoreInput;
	/** Commands and clicks work in every singleplayer world, not only in the bridge's copy. */
	public final boolean allowOtherWorlds;
	/** How the names of the classes begin that the author lets an agent call. */
	public final List<String> allowedCalls;

	private Session(Path folder, Map<?, ?> data) throws IOException {
		this.folder = folder;
		if (!Double.valueOf(PROTOCOL).equals(data.get("protocol"))) {
			throw new IOException("session.json has protocol " + data.get("protocol") + ", this agent speaks " + PROTOCOL
					+ ". Use the agent and server from the same release.");
		}
		gameId = text(data, "game_id");
		token = text(data, "token");
		mcVersion = text(data, "mc_version");
		names = text(data, "names");
		quietStart = option(data, "quiet_start");
		ignoreInput = option(data, "ignore_input");
		allowOtherWorlds = option(data, "allow_other_worlds");
		allowedCalls = list(data, "allowed_calls");
		if (!token.matches("[0-9a-f]{64}")) throw new IOException("session.json has no valid token");
	}

	/** False if it's missing. */
	private static boolean option(Map<?, ?> data, String key) throws IOException {
		if (!data.containsKey("options")) return false;
		Object options = data.get("options");
		if (!(options instanceof Map)) throw new IOException("session.json has broken options");
		Object value = ((Map<?, ?>) options).get(key);
		if (value != null && !(value instanceof Boolean)) throw new IOException("the option " + key + " in session.json must be true or false");
		return Boolean.TRUE.equals(value);
	}

	/** Empty if it's missing. */
	private static List<String> list(Map<?, ?> data, String key) throws IOException {
		List<String> texts = new ArrayList<>();
		Object value = data.get(key);
		if (value != null && !(value instanceof List)) throw new IOException(key + " in session.json must be a list");
		if (value != null) {
			for (Object one : (List<?>) value) {
				if (!(one instanceof String)) throw new IOException(key + " in session.json must hold only texts");
				texts.add((String) one);
			}
		}
		return texts;
	}

	private static String text(Map<?, ?> data, String key) throws IOException {
		Object value = data.get(key);
		if (!(value instanceof String) || ((String) value).isEmpty()) throw new IOException("session.json has no " + key);
		return (String) value;
	}

	public static Session read(Path folder) throws IOException {
		Object data;
		try {
			data = Json.parse(new String(Files.readAllBytes(folder.resolve("session.json")), StandardCharsets.UTF_8));
		} catch (IllegalArgumentException e) {
			throw new IOException("session.json is broken"); // no details: the file holds the token
		}
		if (!(data instanceof Map)) throw new IOException("session.json is broken");
		return new Session(folder, (Map<?, ?>) data);
	}

	/** Moves the finished file into place, so the server never reads half of it. */
	public static void write(Path folder, String name, Map<String, ?> data) throws IOException {
		Path temp = folder.resolve(name + ".tmp");
		Files.write(temp, Json.write(data).getBytes(StandardCharsets.UTF_8));
		Files.move(temp, folder.resolve(name), StandardCopyOption.ATOMIC_MOVE);
	}
}

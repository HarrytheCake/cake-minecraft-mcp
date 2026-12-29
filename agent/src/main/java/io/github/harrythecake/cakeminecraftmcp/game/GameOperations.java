package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.Args;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The operations screen, command, open_screen, use and mods. */
public final class GameOperations {
	private static final long OPEN_LIMIT_MS = 2_000;
	private static final int MAX_COMMAND = 256; // the chat screen's own limit, with the slash
	private static final int MAX_MODS = 300;
	/** Fabric's public API, so it needs no names file. */
	private static final String FABRIC = "net.fabricmc.loader.api.";

	private final Game game;
	private final Screens screens;
	private final ScreenOpener opener;

	public GameOperations(Game game, Screens screens) {
		this(game, screens, OPEN_LIMIT_MS);
	}

	GameOperations(Game game, Screens screens, long openLimitMs) {
		this.game = game;
		this.screens = screens;
		this.opener = new ScreenOpener(game, screens, openLimitMs);
	}

	public void addTo(Map<String, Operation> operations) {
		add(operations, "screen", screens::check, args -> screens.read());
		add(operations, "command", () -> game.names().checkCall(connection(), "connection.command", String.class), this::command);
		game.needs("open_screen", opener::check);
		game.needs("close_screen", opener::checkClose); // the way out of a screen that is refused, also where nothing can be opened
		operations.put("open_screen", args -> {
			game.require(Args.flag(args, "close") ? "close_screen" : "open_screen");
			return opener.open(args);
		});
		Use use = new Use(game, screens);
		add(operations, "use", use::check, use::use);
		add(operations, "mods", () -> fabric("FabricLoader"), args -> mods());
	}

	private void add(Map<String, Operation> operations, String name, Runnable check, Operation operation) {
		game.needs(name, check);
		operations.put(name, args -> {
			game.require(name);
			return operation.run(args);
		});
	}

	private Class<?> connection() {
		return game.names().check(game.client().getClass(), "client.connection");
	}

	private Object command(Map<String, Object> args) {
		String given = Args.text(args, "command");
		String command = given == null ? "" : given.trim();
		if (command.startsWith("/")) command = command.substring(1);
		if (command.isEmpty()) throw Args.bad("command must be a text that isn't empty.");
		if (command.length() >= MAX_COMMAND) throw Args.bad("The command is longer than the " + MAX_COMMAND + " characters the chat screen takes.");
		// the game's server ends the connection if it gets one of these
		if (command.chars().anyMatch(c -> c < ' ' || c == 127 || c == '\u00a7')) {
			throw Args.bad("The command has a line break or another character the chat screen doesn't take.");
		}
		String line = command;
		game.change(() -> {
			Object connection = game.names().follow(game.client(), "client.connection");
			if (connection == null || game.names().follow(game.client(), "client.level") == null) {
				throw new BridgeError("NOT_IN_WORLD", "Commands need a world. Open one first.");
			}
			return game.names().call(connection(), connection, "connection.command", line);
		});
		screens.changed();
		return Collections.emptyMap();
	}

	private Class<?> fabric(String name) {
		try {
			return Class.forName(FABRIC + name, false, game.client().getClass().getClassLoader());
		} catch (ClassNotFoundException e) {
			throw new BridgeError(Names.MISSING, "The bridge can list the mods only on Fabric.");
		}
	}

	private Map<String, Object> mods() {
		return game.act(() -> {
			Class<?> container = fabric("ModContainer");
			Collection<?> all = (Collection<?>) Names.path(fabric("FabricLoader"), null, "getInstance().getAllMods()");
			List<String> mods = new ArrayList<>();
			for (Object mod : all) {
				String line = ScreenReader.orElse("", () -> Names.path(container, mod, "getMetadata().getId()").toString() + " "
						+ Names.path(container, mod, "getMetadata().getVersion().getFriendlyString()"));
				if (!line.isEmpty()) mods.add(line);
			}
			Collections.sort(mods);
			Map<String, Object> result = new LinkedHashMap<>();
			result.put("count", all.size());
			result.put("mods", mods.subList(0, Math.min(MAX_MODS, mods.size())));
			return result;
		});
	}
}

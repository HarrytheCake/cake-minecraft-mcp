package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.util.ArrayList;
import java.util.List;

/** The game's key mappings, pressed as the game counts it, which works for a mapping without a key too. Main thread only. */
final class Keys {
	private final Game game;
	private final Names names;

	Keys(Game game) {
		this.game = game;
		this.names = game.names();
	}

	/** Throws if this version lacks a name. */
	void check() {
		names.check(game.client().getClass(), "client.keys");
		names.check(game.type("key.class"), "key.name");
		names.check(game.type("key.class"), "key.clicks");
	}

	/** Throws if the game ignores its keys now. */
	void refuseWhereIgnored() {
		if (game.screen() != null) {
			throw new BridgeError("SCREEN_OPEN", "The game ignores this key while a screen is open. Close the screen first.");
		}
		game.refuseWhileLoading();
		if (names.follow(game.client(), "client.level") == null) throw new BridgeError("NOT_IN_WORLD", "Keys need a world. Open one first.");
	}

	Object find(String name) {
		refuseWhereIgnored();
		List<String> known = new ArrayList<>();
		for (Object mapping : (Object[]) names.follow(game.client(), "client.keys")) {
			String its = ScreenReader.text(names, game.type("key.class"), mapping, "key.name");
			if (its.isEmpty()) continue; // a mod broke it
			known.add(its);
			if (its.equals(name)) return mapping;
		}
		throw new BridgeError("NO_SUCH_KEY", "There is no key mapping with this name. Similar ones: " + Similar.to(name, known) + ".");
	}

	/** Presses the game hasn't read yet. */
	int clicks(Object mapping) {
		return (Integer) names.follow(game.type("key.class"), mapping, "key.clicks");
	}

	/** Counts one press more for the game's next tick. */
	Object press(Object mapping) {
		names.set(game.type("key.class"), mapping, "key.clicks", clicks(mapping) + 1);
		return mapping;
	}

	void takeBack(Object mapping) {
		if (clicks(mapping) > 0) names.set(game.type("key.class"), mapping, "key.clicks", clicks(mapping) - 1);
	}

	void setDown(Object mapping, boolean down) {
		names.set(game.type("key.class"), mapping, "key.down", down);
	}
}

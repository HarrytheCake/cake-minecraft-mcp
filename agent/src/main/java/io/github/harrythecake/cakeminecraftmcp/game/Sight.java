package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What the player looks at, and turning the player to a block. Main thread only. */
final class Sight {
	static final List<String> SIDES = Arrays.asList("down", "up", "north", "south", "west", "east");
	/** Parts of a block to look at, its middle first. Close to the edges too, for a carpet or a rail. */
	private static final double[] PARTS = {0.5, 0.25, 0.75, 0.03, 0.97};
	private static final int MAX_STATE = 500;

	private final Game game;
	private final Names names;

	Sight(Game game) {
		this.game = game;
		this.names = game.names();
	}

	/** Throws if this version lacks a name. */
	void check() {
		Class<?> client = game.client().getClass();
		names.check(client, "client.player");
		names.check(client, "client.hit");
		names.checkCall(client, "client.pick", float.class);
		Class<?> player = game.type("player.class");
		for (String key : new String[] {"player.x", "player.z", "player.yaw", "player.pitch", "entity.type", "entity.name"}) names.check(player, key);
		if (names.has("player.eye_y")) {
			names.check(player, "player.eye_y");
		} else {
			names.check(player, "player.y");
			names.check(player, "player.eye_height");
		}
		names.checkPut(player, "player.set_yaw", float.class);
		names.checkPut(player, "player.set_pitch", float.class);
		names.check(game.type("hit.class"), "hit.type");
		names.check(game.type("hit.block_class"), "hit.block");
		names.check(game.type("hit.block_class"), "hit.side");
		names.check(game.type("hit.entity_class"), "hit.entity");
		for (String key : new String[] {"pos.x", "pos.y", "pos.z"}) names.check(game.type("pos.class"), key);
		names.checkCall(game.type("level.class"), "level.block", game.type("pos.class"));
	}

	/** Turns the player so that the block, or this side of it, is in the crosshair. True if the player had to turn. */
	boolean aim(int[] block, String side) {
		look();
		if (sees(block, side)) return false;
		Object player = names.follow(game.client(), "client.player");
		Class<?> type = game.type("player.class");
		float yaw = ((Number) names.follow(type, player, "player.yaw")).floatValue();
		float pitch = ((Number) names.follow(type, player, "player.pitch")).floatValue();
		Map<String, Object> middle = null;
		for (double[] part : parts(side)) {
			double x = block[0] + part[0] - number(type, player, "player.x");
			double y = block[1] + part[1] - eyeY(type, player);
			double z = block[2] + part[2] - number(type, player, "player.z");
			turn(type, player, (float) (Math.toDegrees(Math.atan2(z, x)) - 90), (float) -Math.toDegrees(Math.atan2(y, Math.hypot(x, z))));
			look();
			if (sees(block, side)) return true;
			if (middle == null) middle = lookingAt();
		}
		turn(type, player, yaw, pitch);
		look();
		throw new BridgeError("NOT_IN_SIGHT", "The player can't reach this " + (side == null ? "block" : "side of the block")
				+ " from here. In that direction the game sees " + ("nothing".equals(middle.get("type")) ? "nothing within reach" : middle.toString())
				+ ". Move the player with a command such as tp.");
	}

	private double number(Class<?> type, Object target, String key) {
		return ((Number) names.follow(type, target, key)).doubleValue();
	}

	private double eyeY(Class<?> type, Object player) {
		return names.has("player.eye_y") ? number(type, player, "player.eye_y") : number(type, player, "player.y") + number(type, player, "player.eye_height");
	}

	void turn(float yaw, float pitch) {
		turn(game.type("player.class"), names.follow(game.client(), "client.player"), yaw, pitch);
		look();
	}

	private void turn(Class<?> type, Object player, float yaw, float pitch) {
		names.put(type, player, "player.set_yaw", yaw);
		names.put(type, player, "player.set_pitch", pitch);
	}

	/** For a side, the points on it come before those inside, which help with a block that doesn't fill its space. */
	private static List<double[]> parts(String side) {
		List<double[]> all = new ArrayList<>();
		int index = side == null ? -1 : SIDES.indexOf(side);
		if (index >= 0) {
			int axis = index < 2 ? 1 : index < 4 ? 2 : 0;
			for (double a : PARTS) {
				for (double b : PARTS) {
					all.add(axis == 0 ? new double[] {index % 2, a, b} : axis == 1 ? new double[] {a, index % 2, b} : new double[] {a, b, index % 2});
				}
			}
		}
		for (double y : PARTS) for (double x : PARTS) for (double z : PARTS) all.add(new double[] {x, y, z});
		return all;
	}

	/** The game does this before each frame. */
	void look() {
		names.call(game.client().getClass(), game.client(), "client.pick", 1f);
	}

	private boolean sees(int[] block, String side) {
		Object hit = names.follow(game.client(), "client.hit");
		return kind(hit).equals("BLOCK") && Arrays.equals(block, position(hit)) && (side == null || side.equals(side(hit)));
	}

	/** BLOCK, ENTITY or MISS. A miss has a position too, and 1.12.2 has one class for all three. */
	private String kind(Object hit) {
		return hit == null ? "MISS" : ((Enum<?>) names.follow(game.type("hit.class"), hit, "hit.type")).name();
	}

	private int[] position(Object hit) {
		Object pos = names.follow(game.type("hit.block_class"), hit, "hit.block");
		Class<?> type = game.type("pos.class");
		return new int[] {(Integer) names.follow(type, pos, "pos.x"), (Integer) names.follow(type, pos, "pos.y"), (Integer) names.follow(type, pos, "pos.z")};
	}

	private String side(Object hit) {
		return names.follow(game.type("hit.block_class"), hit, "hit.side").toString();
	}

	/** What the game saw when it looked last. */
	Map<String, Object> lookingAt() {
		Object hit = names.follow(game.client(), "client.hit");
		Map<String, Object> result = new LinkedHashMap<>();
		if (kind(hit).equals("BLOCK")) {
			int[] at = position(hit);
			result.put("type", "block");
			result.put("block", Arrays.asList(at[0], at[1], at[2]));
			result.put("side", side(hit));
			result.put("is", ScreenReader.orElse("", () -> state(at)));
		} else if (kind(hit).equals("ENTITY")) {
			Object entity = names.follow(game.type("hit.entity_class"), hit, "hit.entity");
			result.put("type", "entity");
			result.put("is", ScreenReader.text(names, game.type("player.class"), entity, "entity.type"));
			result.put("name", ScreenReader.text(names, game.type("player.class"), entity, "entity.name"));
		} else {
			result.put("type", "nothing");
		}
		return result;
	}

	private String state(int[] at) {
		String text = String.valueOf(names.call(game.type("level.class"), names.follow(game.client(), "client.level"), "level.block", game.pos(at)));
		return text.substring(0, Math.min(MAX_STATE, text.length()));
	}
}

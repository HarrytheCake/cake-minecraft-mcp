package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.Args;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.util.LinkedHashMap;
import java.util.Map;

/** Presses a key in the world, for example to use a block or an item. */
final class Use {
	private static final int MAX_HOLD = 200;
	/** So long until the server knows that the player has turned or sneaks. */
	private static final int SETTLE_TICKS = 2;
	private static final long SETTLE_LIMIT_MS = 1_000;
	private static final long READ_LIMIT_MS = 2_000;

	private final Game game;
	private final Names names;
	private final Screens screens;
	private final Keys keys;
	private final Sight sight;

	Use(Game game, Screens screens) {
		this.game = game;
		this.names = game.names();
		this.screens = screens;
		this.keys = new Keys(game);
		this.sight = new Sight(game);
	}

	/** Throws if this version lacks a name. */
	void check() {
		keys.check();
		names.check(game.type("key.class"), "key.down");
		names.check(game.client().getClass(), "client.tick");
		sight.check();
	}

	/** What is pressed and held. Main thread only. */
	private final class Hand {
		final int[] block;
		final String side;
		final long holdTicks;
		Object key;
		Object sneak;
		boolean pressed;
		boolean read;
		long since;
		long held;

		Hand(int[] block, String side, long holdTicks) {
			this.block = block;
			this.side = side;
			this.holdTicks = holdTicks;
		}

		/** True if the server has to learn something before the press. */
		boolean prepare(String name, boolean sneaking) {
			key = keys.find(name);
			Object sneakKey = sneaking ? keys.find("key.sneak") : null;
			boolean turned = block != null && sight.aim(block, side);
			if (sneakKey == null) return turned;
			keys.setDown(sneakKey, true);
			sneak = sneakKey;
			return true;
		}

		Map<String, Object> press() {
			keys.refuseWhereIgnored(); // much can happen in two ticks
			if (block != null) sight.aim(block, side); // sneaking lowers the eyes
			else sight.look();
			Map<String, Object> at = sight.lookingAt();
			keys.press(key);
			pressed = true;
			if (holdTicks > 0) keys.setDown(key, true);
			since = tick();
			return at;
		}

		/** True once everything is over. */
		boolean finished() {
			if (!read && keys.clicks(key) == 0) read = true;
			boolean over = game.screen() != null || names.follow(game.client(), "client.level") == null; // the game lets go of every key itself
			if (!over && holdTicks > 0) held = tick() - since;
			if (!over && (held < holdTicks || holdTicks == 0 && !read)) return false;
			letGo();
			return true;
		}

		/** Does no harm if it runs twice. */
		void letGo() {
			if (pressed && !read && keys.clicks(key) > 0) keys.takeBack(key);
			pressed = false;
			if (holdTicks > 0 && key != null) keys.setDown(key, false);
			if (sneak != null) keys.setDown(sneak, false);
		}
	}

	private long tick() {
		Object tick = names.follow(game.client(), "client.tick");
		return tick == null ? 0 : ((Number) tick).longValue();
	}

	synchronized Map<String, Object> use(Map<String, Object> args) throws InterruptedException {
		String name = Args.text(args, "key") == null ? "key.use" : Args.text(args, "key");
		int[] block = Args.block(args, "block");
		String side = Args.text(args, "side");
		if (side != null && block == null) throw Args.bad("side needs a block.");
		if (side != null && !Sight.SIDES.contains(side)) throw Args.bad("side must be one of " + String.join(", ", Sight.SIDES) + ".");
		boolean sneak = Args.flag(args, "sneak");
		double hold = Args.number(args, "hold_ticks", 0.0);
		if (!(hold >= 0 && hold <= MAX_HOLD) || hold % 1 != 0) throw Args.bad("hold_ticks must be a whole number from 0 to " + MAX_HOLD + ".");
		if (hold > 0 && name.equals("key.attack")) {
			throw Args.bad("Holding the attack key doesn't mine, because the game wants a captured mouse for that. Press it once, which breaks a block in creative mode.");
		}

		Hand hand = new Hand(block, side, (long) hold);
		Map<String, Object> result = new LinkedHashMap<>();
		boolean over = false;
		try {
			Object[] before = new Object[1];
			boolean wait = game.change(() -> {
				boolean needed = hand.prepare(name, sneak);
				before[0] = game.statusNow();
				hand.since = tick();
				return needed;
			});
			if (wait) await(() -> tick() - hand.since >= SETTLE_TICKS, SETTLE_LIMIT_MS);
			result.put("looking_at", game.change(hand::press));
			result.put("before", before[0]);
			over = await(hand::finished, READ_LIMIT_MS + 100 * (long) hold);
			if (!over) {
				game.onMainThread(() -> { // in one task, so it can't be read just after the error
					hand.finished();
					hand.letGo();
					return null;
				});
				over = true;
			}
			if (!hand.read && hold == 0) {
				throw new BridgeError("KEY_NOT_READ", "The game didn't ask for this key within " + READ_LIMIT_MS
						+ " ms, so the press was taken back. Keys such as jumping only work with hold_ticks.");
			}
			result.put("after", game.onMainThread(game::statusNow));
		} finally {
			screens.changed();
			if (!over) letGo(hand);
		}
		result.put("press_read", hand.read);
		result.put("held_ticks", hand.held);
		return result;
	}

	private void letGo(Hand hand) {
		try {
			game.onMainThread(() -> {
				hand.letGo();
				return null;
			});
		} catch (BridgeError e) { // a frozen game: as soon as it goes on
			game.later(hand::letGo);
		}
	}

	private interface Question {
		boolean ask();
	}

	/** Asks until it's true. False after the limit, because the world's time can stand still. */
	private boolean await(Question question, long limitMs) throws InterruptedException {
		long end = System.nanoTime() + limitMs * 1_000_000;
		while (System.nanoTime() < end) {
			if (game.onMainThread(question::ask)) return true;
			Thread.sleep(10);
		}
		return false;
	}
}

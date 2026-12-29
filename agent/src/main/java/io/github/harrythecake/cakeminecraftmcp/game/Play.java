package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.Args;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The operation play: a list of camera turns, key presses, clicks and typing at the game's own speed, one entry for each tick or at a moment of its own. */
public final class Play {
	/** What the game's input library needs. Main thread only, except for cancel. */
	public interface Input {
		/** True while the game hasn't read the last of it. */
		boolean pending();

		/** In GUI coordinates. The modifiers stay down until {@link #release}. */
		void click(double x, double y, int button, int modifiers);

		void type(String text);

		void enter();

		void release();

		boolean cancel();
	}

	private static final int MOST_STEPS = 500;
	private static final int MOST_AT_ONCE = 20;
	private static final int MOST_TYPED = 100;
	private static final int SHIFT = 1;
	/** Besides the time that its steps need at 20 ticks a second. */
	private static final long LIMIT_MS = 20_000;
	private static final long TICK_MS = 50;
	private static final int LONGEST_AHEAD_S = 90;
	/** So long for one entry if the world's time stands still, as in a paused game. */
	private static final long NO_TICK_MS = 100;
	/** So long the next thing waits until the game has read the keys before it. Some keys, such as jumping, it never reads. */
	private static final long KEYS_MS = 500;

	private final Game game;
	private final Names names;
	private final Screens screens;
	private final Keys keys;
	private final Sight sight;
	private final Input input;
	private final long limitMs;
	private volatile boolean ended;

	public Play(Game game, Screens screens, Input input) {
		this(game, screens, input, LIMIT_MS);
	}

	Play(Game game, Screens screens, Input input, long limitMs) {
		this.game = game;
		this.names = game.names();
		this.screens = screens;
		this.keys = new Keys(game);
		this.sight = new Sight(game);
		this.input = input;
		this.limitMs = limitMs;
	}

	public void addTo(Map<String, Operation> operations) {
		game.needs("play", () -> {
			keys.check();
			sight.check();
			screens.check();
			names.check(game.client().getClass(), "client.tick");
		});
		operations.put("play", args -> {
			game.require("play");
			return play(args);
		});
		// the caller repeats it until play has answered, so one that comes before its play does no harm
		operations.put("end_play", args -> {
			ended = true;
			return new LinkedHashMap<>();
		});
	}

	private static final class Click {
		final String target;
		final double x;
		final double y;
		final int button;
		final int modifiers;

		Click(Map<String, Object> args) {
			known(args, "target", "x", "y", "button", "shift");
			target = Args.text(args, "target");
			boolean point = args.get("x") != null || args.get("y") != null;
			Args.exactlyOne("target, or x and y", target != null, point);
			x = point ? Args.number(args, "x", null) : 0;
			y = point ? Args.number(args, "y", null) : 0;
			double which = Args.number(args, "button", 0.0);
			if (which != 0 && which != 1 && which != 2) throw Args.bad("button must be 0 (left), 1 (right) or 2 (middle).");
			button = (int) which;
			modifiers = Args.flag(args, "shift") ? SHIFT : 0;
		}
	}

	private static final class Step {
		/** Seconds after the start time, or null for the next tick. */
		final Double at;
		final float[] look;
		final List<String> keys = new ArrayList<>();
		final List<Click> clicks = new ArrayList<>();
		final String text;
		final boolean enter;

		Step(Map<String, Object> args) {
			known(args, "at", "look", "keys", "clicks", "text", "enter");
			at = args.get("at") == null ? null : Args.number(args, "at", null);
			look = args.get("look") == null ? null : look(list(args, "look"));
			for (Object key : list(args, "keys")) {
				if (!(key instanceof String)) throw Args.bad("keys must be names of key mappings, such as key.use.");
				keys.add((String) key);
			}
			for (Object click : list(args, "clicks")) clicks.add(new Click(map(click, "Each of clicks")));
			Object typed = args.get("text"); // spaces alone are fine
			if (typed != null && (!(typed instanceof String) || !((String) typed).matches("[^\\p{Cntrl}\\x7f]{1," + MOST_TYPED + "}"))) {
				throw Args.bad("text must be 1 to " + MOST_TYPED + " characters without line breaks. Use enter for that.");
			}
			text = (String) typed;
			enter = Args.flag(args, "enter");
			if (look == null && keys.isEmpty() && clicks.isEmpty() && text == null && !enter) throw Args.bad("Each step needs look, keys, clicks, text or enter.");
		}

		private static float[] look(List<?> given) {
			if (given.size() == 2 && given.get(0) instanceof Number && given.get(1) instanceof Number) {
				float yaw = ((Number) given.get(0)).floatValue();
				float pitch = ((Number) given.get(1)).floatValue();
				if (Math.abs(yaw) <= 360 && Math.abs(pitch) <= 90) return new float[] {yaw, pitch};
			}
			throw Args.bad("look must be [yaw, pitch] in degrees: up to 360 and up to 90, or less than 0.");
		}
	}

	private static List<?> list(Map<String, Object> args, String name) {
		Object value = args.get(name);
		if (value == null) return new ArrayList<>();
		if (value instanceof List && ((List<?>) value).size() <= MOST_AT_ONCE) return (List<?>) value;
		throw Args.bad(name + " must be a list of at most " + MOST_AT_ONCE + ".");
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> map(Object value, String what) {
		if (value instanceof Map) return (Map<String, Object>) value;
		throw Args.bad(what + " must be an object.");
	}

	private static void known(Map<String, Object> args, String... names) {
		for (String name : args.keySet()) if (!Arrays.asList(names).contains(name)) throw Args.bad("Unknown: " + name + ". Known: " + String.join(", ", names) + ".");
	}

	/** One request. Everything but the constructor on the main thread. */
	private final class Run {
		final Deque<Step> steps = new ArrayDeque<>();
		final int all;
		final Map<String, Object> mappings = new HashMap<>();
		/** What the present entry still has to do in the open screen. */
		final Deque<Runnable> inputs = new ArrayDeque<>();
		final Map<String, Object> failed = new LinkedHashMap<>();
		String firstProblem;
		boolean held;
		int pressed;
		int clicked;
		int played;
		long lastTick = Long.MIN_VALUE;
		long lastTime;

		/** The start time as System.nanoTime() tells it. */
		final long start;
		double lastAt;
		boolean hasMoments;
		long latestMs;

		Run(List<?> given, Double startTime) throws InterruptedException {
			for (Object one : given) {
				Step step = new Step(map(one, "Each step"));
				steps.add(step);
				if (step.at == null) continue;
				if (!(step.at >= lastAt)) throw Args.bad("at must be 0 or more, and never less than in a step before.");
				lastAt = step.at;
				hasMoments = true;
			}
			all = steps.size();
			if (hasMoments && (startTime == null || !(startTime >= 0))) throw Args.bad("Steps with at need start_time, in seconds since 1970.");
			if (!hasMoments) {
				start = 0;
				return;
			}
			double ahead = startTime + lastAt - System.currentTimeMillis() / 1000.0;
			if (!(ahead <= LONGEST_AHEAD_S)) throw Args.bad("The last step must be at most " + LONGEST_AHEAD_S + " s from now.");
			long before = System.currentTimeMillis();
			long now;
			do { // on some systems it moves on only every 16 ms, and is right only then
				Thread.yield();
				now = System.currentTimeMillis();
			} while (now == before);
			start = System.nanoTime() + (long) ((startTime * 1000 - now) * 1e6);
		}

		/** Nanoseconds since the step's moment, or less than 0 before it. */
		private long since(double at) {
			return System.nanoTime() - start - (long) (at * 1e9);
		}

		long limitMs() {
			long ticks = steps.stream().filter(step -> step.at == null).count();
			return limitMs + ticks * TICK_MS + (hasMoments ? Math.max(0, -since(lastAt) / 1_000_000) : 0);
		}

		/** True once the game has read everything but the last keys. */
		boolean goOn() {
			if (input.pending()) return false;
			if (held) {
				input.release(); // in a task of its own: some libraries look at the keys only after the task of the click
				held = false;
				return false;
			}
			long now = System.nanoTime() / 1_000_000;
			if (now - lastTime < KEYS_MS && !keysRead()) return false;
			if (inputs.isEmpty()) {
				if (played < all - steps.size()) played++; // the one before is over
				if (steps.isEmpty()) return true;
				Object time = names.follow(game.client(), "client.tick");
				long tick = time == null ? 0 : ((Number) time).longValue();
				Double at = steps.element().at;
				if (at != null) {
					long late = since(at);
					if (late < 0) return false;
					latestMs = Math.max(latestMs, late / 1_000_000);
				} else if (tick == lastTick && now - lastTime < NO_TICK_MS) {
					return false;
				}
				lastTick = tick;
				lastTime = now;
				begin(steps.remove());
				if (!keysRead()) return false; // one of them may open the screen for the rest
			}
			// Only one: it may open the server list or the author's worlds, and that is checked before each turn, not within it
			if (!inputs.isEmpty()) attempt(inputs.remove());
			return false;
		}

		private void begin(Step step) {
			if (step.look != null) attempt(() -> {
				keys.refuseWhereIgnored();
				sight.turn(step.look[0], step.look[1]);
			});
			for (String name : step.keys) attempt(() -> {
				keys.refuseWhereIgnored();
				Object mapping = mappings.get(name);
				if (mapping == null) mappings.put(name, mapping = keys.find(name));
				keys.press(mapping);
				pressed++;
			});
			for (Click click : step.clicks) inputs.add(() -> click(click));
			if (step.text != null) inputs.add(() -> {
				needsScreen("type into");
				input.type(step.text);
			});
			if (step.enter) inputs.add(() -> {
				needsScreen("press enter in");
				input.enter();
			});
		}

		private void needsScreen(String what) {
			if (!screens.isOpen()) throw new BridgeError("NO_SCREEN", "No screen is open, so there is nothing to " + what + ".");
		}

		private void click(Click click) {
			if (click.target == null) needsScreen("click");
			Screens.Spot spot = click.target == null ? null : screens.byId(click.target, false);
			held = click.modifiers != 0;
			input.click(spot == null ? click.x : spot.x, spot == null ? click.y : spot.y, click.button, click.modifiers);
			clicked++;
		}

		/** What can't be done now is counted, and the next thing goes on: at this speed screens come and go. */
		private void attempt(Runnable work) {
			try {
				work.run();
			} catch (BridgeError e) {
				failed.merge(e.code(), 1, (a, b) -> (Integer) a + (Integer) b);
				if (firstProblem == null) firstProblem = e.getMessage();
			}
		}

		boolean keysRead() {
			return mappings.values().stream().allMatch(mapping -> keys.clicks(mapping) == 0);
		}

		/** Nothing of it may happen later. */
		void end() {
			for (Object mapping : mappings.values()) while (keys.clicks(mapping) > 0) keys.takeBack(mapping);
			if (held) input.release();
			held = false;
		}
	}

	private synchronized Map<String, Object> play(Map<String, Object> args) throws InterruptedException {
		Object given = args.get("steps");
		if (!(given instanceof List) || ((List<?>) given).isEmpty() || ((List<?>) given).size() > MOST_STEPS) {
			throw Args.bad("steps must be a list of 1 to " + MOST_STEPS + ".");
		}
		ended = false;
		Run run = new Run((List<?>) given, args.get("start_time") == null ? null : Args.number(args, "start_time", null));
		long limitMs = run.limitMs();
		long begin = System.nanoTime();
		boolean finished = false;
		try {
			finished = await(run::goOn, limitMs);
			if (finished) await(run::keysRead, KEYS_MS);
		} finally {
			if (!finished) input.cancel();
			screens.changed();
			try {
				game.onMainThread(() -> {
					run.end();
					return null;
				});
			} catch (BridgeError e) { // a frozen game: as soon as it goes on
				game.later(run::end);
			}
		}
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("played", run.played);
		result.put("keys", run.pressed);
		result.put("clicks", run.clicked);
		result.put("seconds", Math.round((System.nanoTime() - begin) / 1e8) / 10.0);
		if (run.hasMoments) result.put("latest_ms", run.latestMs);
		result.put("failed", run.failed);
		if (run.firstProblem != null) result.put("first_problem", run.firstProblem);
		if (!finished) result.put("why", "Only " + run.played + " of " + run.all + " steps were played" + (ended ? " before it was ended." : " within " + limitMs / 1000.0 + " s."));
		result.put("after", game.onMainThread(game::statusNow));
		return result;
	}

	private interface Question {
		boolean ask();
	}

	private boolean await(Question question, long limitMs) throws InterruptedException {
		long end = System.nanoTime() + limitMs * 1_000_000;
		while (System.nanoTime() < end && !ended) {
			if (game.change(question::ask)) return true;
			Thread.sleep(5);
		}
		return false;
	}
}

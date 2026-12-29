package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.Args;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import io.github.harrythecake.cakeminecraftmcp.game.Game;
import io.github.harrythecake.cakeminecraftmcp.game.Play;
import io.github.harrythecake.cakeminecraftmcp.game.Screens;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** The operations window, click, scroll and type. */
public final class ClickOperations {
	private static final long READ_LIMIT_MS = 5_000;
	private static final int MAX_SCROLL = 100;
	private static final int MAX_TYPED = 1_000;
	private static final int ESCAPE = 256;
	/** GLFW's codes. No F keys: they change the author's settings or write files. */
	private static final Map<String, Integer> KEYS = new LinkedHashMap<>();

	static {
		String[] names = {"escape", "enter", "tab", "backspace", null, "delete", "right", "left", "down", "up", "page_up", "page_down", "home", "end"};
		for (int i = 0; i < names.length; i++) if (names[i] != null) KEYS.put(names[i], ESCAPE + i);
		KEYS.put("space", 32);
	}

	private final Game game;
	private final Clicker clicker;
	private final Screens screens;
	private final long readLimitMs;

	public ClickOperations(Game game, Clicker clicker, Screens screens) {
		this(game, clicker, screens, READ_LIMIT_MS);
	}

	ClickOperations(Game game, Clicker clicker, Screens screens, long readLimitMs) {
		this.game = game;
		this.clicker = clicker;
		this.screens = screens;
		this.readLimitMs = readLimitMs;
	}

	public void addTo(Map<String, Operation> operations) {
		operations.put("window", args -> window());
		operations.put("click", this::click);
		operations.put("scroll", this::scroll);
		operations.put("type", this::type);
		game.needs("type", screens::checkFocus);
		game.needs("click", game::checkGuiSize);
	}

	/** For much input in a row, without waiting for each part of it here. */
	public Play.Input input() {
		return new Play.Input() {
			@Override
			public boolean pending() {
				return clicker.pending();
			}

			@Override
			public void click(double x, double y, int button, int modifiers) {
				int[] size = clicker.windowSize();
				if (size[0] <= 0 || size[1] <= 0) throw new BridgeError("WINDOW_MINIMISED", "The game's window is minimised.");
				double[] at = inWindow(x, y, size);
				if (!(at[0] >= 0 && at[1] >= 0 && at[0] < size[0] && at[1] < size[1])) throw Args.bad("The point is outside the window.");
				clicker.click(at[0], at[1], button, modifiers);
			}

			@Override
			public void type(String text) {
				clicker.type(text);
			}

			@Override
			public void enter() {
				clicker.key(KEYS.get("enter"), 0);
			}

			@Override
			public void release() {
				clicker.release();
			}

			@Override
			public boolean cancel() {
				return clicker.cancel();
			}
		};
	}

	private Map<String, Object> window() {
		int[] size = game.act(clicker::windowSize);
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("width", size[0]);
		result.put("height", size[1]);
		return result;
	}

	private synchronized Map<String, Object> click(Map<String, Object> args) throws InterruptedException {
		Place place = new Place(args, true);
		double button = Args.number(args, "button", 0.0);
		if (button != 0 && button != 1 && button != 2) throw Args.bad("button must be 0 (left), 1 (right) or 2 (middle).");
		int modifiers = modifiers(args);
		place.await();
		Map<String, Object> result = send("click", modifiers, () -> {
			double[] at = place.find();
			return () -> clicker.click(at[0], at[1], (int) button, modifiers);
		});
		if (place.found != null) result.put("clicked", place.found);
		return result;
	}

	private synchronized Map<String, Object> scroll(Map<String, Object> args) throws InterruptedException {
		Place place = new Place(args, false);
		double amount = Args.number(args, "amount", null);
		if (!(Math.abs(amount) <= MAX_SCROLL) || amount == 0 || amount % 1 != 0) {
			throw Args.bad("amount must be a whole number between -" + MAX_SCROLL + " and " + MAX_SCROLL + ", but not 0.");
		}
		place.await();
		Map<String, Object> result = send("scroll", 0, () -> {
			double[] at = place.find();
			return () -> clicker.scroll(at[0], at[1], amount);
		});
		if (place.found != null) result.put("at", place.found);
		return result;
	}

	private synchronized Map<String, Object> type(Map<String, Object> args) throws InterruptedException {
		String key = Args.text(args, "key");
		Object text = args.get("text"); // spaces alone are fine
		if (text != null && (!(text instanceof String) || !((String) text).matches("[^\\p{Cntrl}\\x7f]{1," + MAX_TYPED + "}"))) {
			throw Args.bad("text must be 1 to " + MAX_TYPED + " characters without line breaks. Press enter with key.");
		}
		Args.exactlyOne("text and key", text != null, key != null);
		int modifiers = modifiers(args);
		if (text != null && modifiers != 0) throw Args.bad("shift and ctrl belong to key. Write capital letters in text.");
		int code = key == null ? 0 : keyCode(key);
		if ((modifiers & Clicker.CTRL) != 0 && code == 'B') throw Args.bad("Ctrl+B would switch the narrator and save that in the author's settings.");
		if ((modifiers & Clicker.CTRL) != 0 && (code == 'C' || code == 'V' || code == 'X')) {
			throw Args.bad("Ctrl with C, V or X would use the author's own clipboard.");
		}
		game.require("type");
		Map<String, Object> result = send(text != null ? "text" : "key", modifiers, () -> {
			if (!screens.isOpen() && code != ESCAPE) {
				throw new BridgeError("NO_SCREEN", "No screen is open, so there is nothing to type into. Only escape works here: it opens the pause menu.");
			}
			return () -> {
				if (text != null) clicker.type((String) text);
				else clicker.key(code, modifiers);
			};
		});
		try {
			result.put("focused", game.onMainThread(screens::focused));
		} catch (BridgeError e) {
			throw new BridgeError(e.code(), "The " + (text != null ? "text" : "key") + " was sent. After that: " + e.getMessage());
		}
		return result;
	}

	private static int modifiers(Map<String, Object> args) {
		return (Args.flag(args, "shift") ? Clicker.SHIFT : 0) | (Args.flag(args, "ctrl") ? Clicker.CTRL : 0);
	}

	/** GLFW's code. Its codes for letters and digits are the characters themselves. */
	private static int keyCode(String key) {
		String name = key.trim().toLowerCase(Locale.ROOT);
		if (name.matches("[a-z0-9]")) return name.toUpperCase(Locale.ROOT).charAt(0);
		Integer code = KEYS.get(name);
		if (code == null) throw Args.bad("key must be a letter, a digit or one of " + String.join(", ", KEYS.keySet()) + ".");
		return code;
	}

	/** Where to click or scroll, as the caller says it. */
	private final class Place {
		private final String target;
		private final String text;
		private final boolean atPoint;
		private final double x;
		private final double y;
		private final boolean gui;
		/** The wheel works over a widget that is switched off too. */
		private final boolean alsoInactive;
		/** The widget or slot, once {@link #find} has run. Null for a point. */
		Map<String, Object> found;

		Place(Map<String, Object> args, boolean needed) {
			alsoInactive = !needed;
			target = Args.text(args, "target");
			text = Args.text(args, "text");
			atPoint = args.get("x") != null || args.get("y") != null;
			if (needed || target != null || text != null || atPoint) {
				Args.exactlyOne("target, text, or x and y", target != null, text != null, atPoint);
			}
			x = atPoint ? Args.number(args, "x", null) : 0;
			y = atPoint ? Args.number(args, "y", null) : 0;
			String unit = Args.text(args, "unit");
			if (unit != null && !unit.equals("window") && !unit.equals("gui")) throw Args.bad("unit must be window or gui.");
			gui = "gui".equals(unit);
		}

		/** Before the main thread's part. */
		void await() throws InterruptedException {
			if (target == null && text == null) return;
			game.require("screen");
			screens.awaitFrame();
		}

		/** In window pixels; without a place the middle. Main thread only. */
		double[] find() {
			int[] size = clicker.windowSize();
			if (size[0] <= 0 || size[1] <= 0) throw new BridgeError("WINDOW_MINIMISED", "The game's window is minimised.");
			double[] at = atPoint ? new double[] {x, y} : new double[] {size[0] / 2.0, size[1] / 2.0};
			if (target != null || text != null) {
				Screens.Spot spot = target != null ? screens.byId(target, alsoInactive) : screens.byText(text, alsoInactive);
				found = spot.clicked;
				at = inWindow(spot.x, spot.y, size);
			} else if (atPoint && gui) {
				at = inWindow(x, y, size);
			}
			if (!(at[0] >= 0 && at[1] >= 0 && at[0] < size[0] && at[1] < size[1])) {
				throw Args.bad("The point is outside the window, which is " + size[0] + "x" + size[1] + " pixels.");
			}
			return at;
		}
	}

	/**
	 * Sends input to the game and waits until it has read it. The preparation runs on the main thread, throws if the input
	 * makes no sense now, and returns what sends it.
	 */
	private Map<String, Object> send(String what, int modifiers, Supplier<Runnable> preparation) throws InterruptedException {
		Map<String, Object> result = new LinkedHashMap<>();
		AtomicBoolean gaveUp = new AtomicBoolean();
		Callable<Map<String, Object>> sending = () -> {
			game.refuseWhileLoading();
			Runnable input = preparation.get();
			Map<String, Object> before = game.statusNow();
			if (gaveUp.get()) return null;
			boolean readLater = false;
			try {
				input.run();
				readLater = modifiers != 0 && clicker.pending();
			} finally {
				// GLFW: the game puts what its callbacks do behind this task, and looks at the keys only then. The others read later.
				if (modifiers != 0 && !readLater) game.later(clicker::release);
				screens.changed();
			}
			return before;
		};
		try {
			result.put("before", game.change(sending));
		} catch (BridgeError e) {
			if ("GAME_NOT_RESPONDING".equals(e.code())) {
				gaveUp.set(true);
				if (modifiers != 0) game.later(() -> { // it may have been sent just before
					if (clicker.pending()) clicker.cancel();
					clicker.release();
				});
			}
			throw e;
		}
		// 1.12 reads the mouse 20 times a second, SDL once a frame: wait for that, then one more turn
		long end = System.nanoTime() + readLimitMs * 1_000_000;
		boolean settled = false;
		boolean released = modifiers == 0;
		try {
			while (game.onMainThread(clicker::pending)) {
				if (System.nanoTime() > end) {
					settled = true; // withdrawn here, to say in the message whether that worked
					throw new BridgeError("CLICK_NOT_READ", "The game didn't read the " + what + ". It may be loading. The " + what + " "
							+ (clicker.cancel() ? "was withdrawn." : "may still happen."));
				}
				Thread.sleep(10);
			}
			settled = true;
			if (!released) { // also needed for GLFW: a game that left its world has forgotten the release above
				game.onMainThread(() -> {
					clicker.release();
					return null;
				});
				released = true;
			}
			result.put("after", game.onMainThread(game::statusNow));
		} catch (BridgeError e) {
			if (!"GAME_NOT_RESPONDING".equals(e.code())) throw e;
			settled = true;
			throw new BridgeError(e.code(), "The " + what + (clicker.cancel() ? " was withdrawn. " : " was sent. After that: ") + e.getMessage());
		} finally {
			if (!settled) clicker.cancel(); // input reported as failed must not happen later
			if (!released) game.later(clicker::release);
		}
		return result;
	}

	/** From GUI coordinates to window pixels. */
	private double[] inWindow(double x, double y, int[] window) {
		int[] gui = game.guiSize();
		return new double[] {x * window[0] / gui[0], y * window[1] / gui[1]};
	}
}

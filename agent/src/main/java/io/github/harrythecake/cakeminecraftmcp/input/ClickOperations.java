package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.Args;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import io.github.harrythecake.cakeminecraftmcp.game.Game;
import io.github.harrythecake.cakeminecraftmcp.game.Screens;
import java.util.LinkedHashMap;
import java.util.Map;

/** The operations window and click. */
public final class ClickOperations {
	private static final long READ_LIMIT_MS = 5_000;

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
		game.needs("click", () -> {
			game.names().check(game.client().getClass(), "client.gui_width");
			game.names().check(game.client().getClass(), "client.gui_height");
		});
	}

	private Map<String, Object> window() {
		int[] size = game.act(clicker::windowSize);
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("width", size[0]);
		result.put("height", size[1]);
		return result;
	}

	private synchronized Map<String, Object> click(Map<String, Object> args) throws InterruptedException {
		String target = Args.text(args, "target");
		String text = Args.text(args, "text");
		boolean atPoint = args.get("x") != null || args.get("y") != null;
		Args.exactlyOne("target, text, or x and y", target != null, text != null, atPoint);
		double x = atPoint ? Args.number(args, "x", null) : 0;
		double y = atPoint ? Args.number(args, "y", null) : 0;
		String unit = Args.text(args, "unit");
		if (unit != null && !unit.equals("window") && !unit.equals("gui")) throw Args.bad("unit must be window or gui.");
		double button = Args.number(args, "button", 0.0);
		if (button != 0 && button != 1 && button != 2) throw Args.bad("button must be 0 (left), 1 (right) or 2 (middle).");
		int modifiers = (Args.flag(args, "shift") ? Clicker.SHIFT : 0) | (Args.flag(args, "ctrl") ? Clicker.CTRL : 0);
		if (!atPoint) {
			game.require("screen");
			screens.awaitFrame();
		}

		Map<String, Object> clicked = new LinkedHashMap<>();
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("before", game.change(() -> {
			int[] size = clicker.windowSize();
			if (size[0] <= 0 || size[1] <= 0) throw new BridgeError("WINDOW_MINIMISED", "The game's window is minimised.");
			game.refuseWhileLoading();
			double[] at = {x, y};
			if (!atPoint) {
				Screens.Spot spot = target != null ? screens.byId(target) : screens.byText(text);
				clicked.putAll(spot.clicked);
				at = inWindow(spot.x, spot.y, size);
			} else if ("gui".equals(unit)) {
				at = inWindow(x, y, size);
			}
			if (!(at[0] >= 0 && at[1] >= 0 && at[0] < size[0] && at[1] < size[1])) {
				throw Args.bad("The point is outside the window, which is " + size[0] + "x" + size[1] + " pixels.");
			}
			Map<String, Object> before = game.statusNow();
			try {
				clicker.click(at[0], at[1], (int) button, modifiers);
			} finally {
				// the game puts what its callbacks do behind this task, and looks at the keys only then
				if (modifiers != 0) game.later(clicker::release);
				screens.changed();
			}
			return before;
		}));
		// 1.12 reads the mouse 20 times a second, SDL once a frame: wait for that, then one more turn
		long end = System.nanoTime() + readLimitMs * 1_000_000;
		boolean settled = false;
		try {
			while (game.onMainThread(clicker::pending)) {
				if (System.nanoTime() > end) {
					settled = true; // withdrawn here, to say in the message whether that worked
					throw new BridgeError("CLICK_NOT_READ", "The game didn't read the click. It may be loading. The click "
							+ (clicker.cancel() ? "was withdrawn." : "may still happen."));
				}
				Thread.sleep(10);
			}
			settled = true;
			if (modifiers != 0) { // a game that left its world has forgotten the release above
				game.onMainThread(() -> {
					clicker.release();
					return null;
				});
			}
			result.put("after", game.onMainThread(game::statusNow));
		} catch (BridgeError e) {
			if (!"GAME_NOT_RESPONDING".equals(e.code())) throw e;
			throw new BridgeError(e.code(), "The click was sent. After that: " + e.getMessage());
		} finally {
			if (!settled) clicker.cancel(); // a click reported as failed must not happen later
		}
		if (!atPoint) result.put("clicked", clicked);
		return result;
	}

	/** From GUI coordinates to window pixels. */
	private double[] inWindow(double x, double y, int[] window) {
		int[] gui = game.guiSize();
		return new double[] {x * window[0] / gui[0], y * window[1] / gui[1]};
	}
}

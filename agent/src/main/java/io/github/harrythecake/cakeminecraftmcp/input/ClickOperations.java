package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import io.github.harrythecake.cakeminecraftmcp.game.Game;
import java.util.LinkedHashMap;
import java.util.Map;

/** The operations window and click. */
public final class ClickOperations {
	private static final long READ_LIMIT_MS = 5_000;

	private final Game game;
	private final Clicker clicker;
	private final long readLimitMs;

	public ClickOperations(Game game, Clicker clicker) {
		this(game, clicker, READ_LIMIT_MS);
	}

	ClickOperations(Game game, Clicker clicker, long readLimitMs) {
		this.game = game;
		this.clicker = clicker;
		this.readLimitMs = readLimitMs;
	}

	public void addTo(Map<String, Operation> operations) {
		operations.put("window", args -> window());
		operations.put("click", this::click);
	}

	private Map<String, Object> window() {
		int[] size = game.onMainThread(clicker::windowSize);
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("width", size[0]);
		result.put("height", size[1]);
		return result;
	}

	private synchronized Map<String, Object> click(Map<String, Object> args) throws InterruptedException {
		double x = number(args, "x", null);
		double y = number(args, "y", null);
		double button = number(args, "button", 0.0);
		if (button != 0 && button != 1 && button != 2) throw bad("button must be 0 (left), 1 (right) or 2 (middle).");

		Map<String, Object> result = new LinkedHashMap<>();
		result.put("before", game.onMainThread(() -> {
			int[] size = clicker.windowSize();
			if (size[0] <= 0 || size[1] <= 0) throw new BridgeError("WINDOW_MINIMISED", "The game's window is minimised.");
			if (!(x >= 0 && y >= 0 && x < size[0] && y < size[1])) {
				throw bad("The point is outside the window, which is " + size[0] + "x" + size[1] + ".");
			}
			Map<String, Object> before = game.statusNow();
			clicker.click(x, y, (int) button);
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
		} finally {
			if (!settled) clicker.cancel(); // a click reported as failed must not happen later
		}
		result.put("after", game.onMainThread(game::statusNow));
		return result;
	}

	private static double number(Map<String, Object> args, String name, Double otherwise) {
		Object value = args.containsKey(name) ? args.get(name) : otherwise;
		if (value instanceof Number) return ((Number) value).doubleValue();
		throw bad(name + " must be a number.");
	}

	private static BridgeError bad(String message) {
		return new BridgeError("BAD_REQUEST", message);
	}
}

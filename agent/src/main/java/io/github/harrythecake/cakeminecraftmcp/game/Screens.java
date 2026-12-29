package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.game.ScreenReader.Element;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The current screen for the caller: what is on it, and where to click for an id or a text. */
public final class Screens {
	private static final int MAX_ENTRIES = 200;
	private static final int MAX_NAMED = 20;
	private static final int MAX_SNAPSHOTS = 16;
	/** Long enough for a new frame at 4 FPS: buttons in list rows get their position only when they are drawn. */
	private static final long FRAME_MS = 250;
	private static final Pattern ID = Pattern.compile("(\\d{1,9})\\.(s?\\d{1,9})");

	/** Where to click, in GUI coordinates, and what is there. */
	public static final class Spot {
		public final double x;
		public final double y;
		public final Map<String, Object> clicked;

		Spot(double x, double y, Map<String, Object> clicked) {
			this.x = x;
			this.y = y;
			this.clicked = clicked;
		}
	}

	/** What the ids of one answer stand for. Weak: a closed screen must not stay in memory. */
	private static final class Snapshot {
		final WeakReference<Object> screen;
		/** The part of the id after the dot → widget, row or slot. */
		final Map<String, WeakReference<Object>> things = new HashMap<>();

		Snapshot(Object screen) {
			this.screen = new WeakReference<>(screen);
		}
	}

	private final Game game;
	private final long frameMs;
	/** Main thread only, as is the number of the last one. */
	private final Map<Integer, Snapshot> snapshots = new LinkedHashMap<Integer, Snapshot>() {
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<Integer, Snapshot> oldest) {
			return size() > MAX_SNAPSHOTS;
		}
	};
	private int number;
	private volatile long changed;

	public Screens(Game game) {
		this(game, FRAME_MS);
	}

	Screens(Game game, long frameMs) {
		this.game = game;
		this.frameMs = frameMs;
		changed();
	}

	/** Throws if this version lacks a name that is needed here. */
	public void check() {
		game.names().check(game.client().getClass(), "client.screen");
		game.checkGuiSize();
		if (hasTitles()) game.names().check(game.type("screen.class"), "screen.title");
		ScreenReader.check(game);
	}

	/** 1.12.2 has none. */
	private boolean hasTitles() {
		return game.names().has("screen.title") || !ScreenReader.usesFields(game.names());
	}

	/** The bridge did something that can change the screen. */
	public void changed() {
		changed = System.nanoTime();
	}

	/** Waits until the last change has been drawn. Never on the main thread. */
	public void awaitFrame() throws InterruptedException {
		long left = frameMs - (System.nanoTime() - changed) / 1_000_000;
		if (left > 0) Thread.sleep(left);
	}

	public Map<String, Object> read() throws InterruptedException {
		awaitFrame();
		return game.act(() -> {
			Object screen = game.screen();
			int[] size = game.guiSize();
			Map<String, Object> result = new LinkedHashMap<>();
			result.put("screen", screen == null ? null : Game.simpleName(screen.getClass()));
			result.put("class", screen == null ? null : screen.getClass().getName());
			result.put("title", screen == null || !hasTitles() ? null : ScreenReader.text(game.names(), game.type("screen.class"), screen, "screen.title"));
			result.put("width", size[0]);
			result.put("height", size[1]);
			List<Object> widgets = new ArrayList<>();
			List<Object> slots = new ArrayList<>();
			int more = 0;
			if (screen != null) {
				ScreenReader reader = new ScreenReader(game, screen);
				String snapshot = remember(screen, reader);
				reader.widgets.stream().limit(MAX_ENTRIES).forEach(w -> widgets.add(reader.describeWidget(snapshot + w.index, w)));
				reader.slots.stream().limit(MAX_ENTRIES).forEach(s -> slots.add(reader.describeSlot(snapshot + "s" + s.index, s)));
				more = reader.leftOut + reader.widgets.size() - widgets.size() + reader.slots.size() - slots.size();
			}
			result.put("widgets", widgets);
			result.put("slots", slots);
			result.put("more", more);
			return result;
		});
	}

	/** Returns the beginning of the ids. */
	private String remember(Object screen, ScreenReader reader) {
		Snapshot snapshot = new Snapshot(screen);
		for (Element w : reader.widgets) snapshot.things.put("" + w.index, new WeakReference<>(w.thing));
		for (Element s : reader.slots) snapshot.things.put("s" + s.index, new WeakReference<>(s.thing));
		snapshots.put(++number, snapshot);
		return number + ".";
	}

	/** Main thread only. */
	public boolean isOpen() {
		return game.screen() != null;
	}

	/** Throws if this version lacks a name {@link #focused} needs. */
	public void checkFocus() {
		game.names().check(game.client().getClass(), "client.screen");
		if (ScreenReader.usesFields(game.names())) game.names().check(game.type("textbox.class"), "textbox.focused");
		else game.names().check(game.type("container.class"), "container.focused");
		game.names().check(game.type("widget.class"), "widget.text");
		game.names().check(game.type("textbox.class"), "textbox.value");
	}

	/** What gets the keyboard, or null if nothing has the focus. Main thread only. */
	public Map<String, Object> focused() {
		if (ScreenReader.usesFields(game.names())) return ScreenReader.focusedBox(game, game.screen());
		Class<?> container = game.type("container.class");
		Object thing = null;
		Object next = game.screen();
		for (int depth = 0; next != null && depth < ScreenReader.MAX_DEPTH; depth++) {
			Object parent = next;
			next = container.isInstance(parent) ? ScreenReader.orElse(null, () -> game.names().follow(container, parent, "container.focused")) : null;
			if (next != null) thing = next;
		}
		return thing == null ? null : ScreenReader.describeFocused(game, thing);
	}

	/** Main thread only. The present place of what had this id. */
	public Spot byId(String id, boolean alsoInactive) {
		Matcher parts = ID.matcher(id);
		if (!parts.matches()) throw new BridgeError("BAD_REQUEST", "target must be an id from screen, such as 7.3 or 7.s12.");
		Snapshot snapshot = snapshots.get(Integer.valueOf(parts.group(1)));
		Object screen = game.screen();
		if (snapshot == null || screen == null || snapshot.screen.get() != screen) {
			throw changed("The id " + id + " doesn't belong to the current screen.");
		}
		WeakReference<Object> wanted = snapshot.things.get(parts.group(2));
		if (wanted == null) throw new BridgeError("NO_SUCH_WIDGET", "The screen never had an id " + id + ".");
		game.refuseWhileLoading();
		ScreenReader reader = new ScreenReader(game, screen);
		for (Element e : parts.group(2).startsWith("s") ? reader.slots : reader.widgets) {
			if (e.thing == wanted.get()) return spot(id, reader, e, alsoInactive);
		}
		throw changed("What had the id " + id + " is gone, or can't be seen any more.");
	}

	private static BridgeError changed(String why) {
		return new BridgeError("SCREEN_CHANGED", why + " Read the screen again.");
	}

	/** Main thread only. The only widget with exactly this text; upper and lower case count the same. */
	public Spot byText(String text, boolean alsoInactive) {
		Object screen = game.screen();
		if (screen == null) throw new BridgeError("NO_SUCH_WIDGET", "No screen is open.");
		game.refuseWhileLoading();
		ScreenReader reader = new ScreenReader(game, screen);
		String wanted = ScreenReader.cut(text.trim());
		List<Element> found = new ArrayList<>();
		List<String> others = new ArrayList<>();
		for (Element w : reader.widgets) {
			String its = reader.text(w).trim();
			if (its.equalsIgnoreCase(wanted)) found.add(w);
			else if (!its.isEmpty() && others.size() < MAX_NAMED && !others.contains(its)) others.add(its);
		}
		if (found.isEmpty()) {
			throw new BridgeError("NO_SUCH_WIDGET", "No widget has this text. " + (others.isEmpty() ? "None has any text."
					: "Some that exist: " + others.stream().map(o -> '"' + o + '"').collect(Collectors.joining(", "))));
		}
		String snapshot = remember(screen, reader);
		if (found.size() > 1) {
			throw new BridgeError("SEVERAL_WIDGETS", found.size() + " widgets have this text. Use one of these ids as target: "
					+ found.stream().limit(MAX_NAMED).map(w -> snapshot + w.index).collect(Collectors.joining(", ")));
		}
		return spot(snapshot + found.get(0).index, reader, found.get(0), alsoInactive);
	}

	private static Spot spot(String id, ScreenReader reader, Element e, boolean alsoInactive) {
		if (!e.active && !alsoInactive) throw new BridgeError("WIDGET_INACTIVE", "This widget is switched off, so a click does nothing.");
		Map<String, Object> clicked = new LinkedHashMap<>();
		clicked.put("id", id);
		clicked.put("type", Game.simpleName(e.thing.getClass()));
		clicked.put("text", reader.text(e));
		clicked.put("x", e.aimX);
		clicked.put("y", e.aimY);
		return new Spot(e.aimX, e.aimY, clicked);
	}
}

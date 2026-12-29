package io.github.harrythecake.cakeminecraftmcp.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

/**
 * One look at a screen: everything on it that can be seen and clicked. Main thread only. Screens come from any mod, so
 * nothing they do may stop the reading: what can't be read is counted in {@link #leftOut}.
 */
final class ScreenReader {
	/** More than any real screen has. A broken one can have no end. */
	private static final int MAX_VISITS = 5_000;
	static final int MAX_DEPTH = 64;
	private static final int MAX_TEXT = 500;
	private static final int SLOT_SIZE = 16;

	/** A rectangle in GUI coordinates. */
	private static final class Area {
		final int left;
		final int top;
		final int right;
		final int bottom;

		Area(int left, int top, int right, int bottom) {
			this.left = left;
			this.top = top;
			this.right = right;
			this.bottom = bottom;
		}

		Area and(Area other) {
			return new Area(Math.max(left, other.left), Math.max(top, other.top), Math.min(right, other.right), Math.min(bottom, other.bottom));
		}

		boolean isEmpty() {
			return left >= right || top >= bottom;
		}
	}

	/** A widget, a list row or a slot. */
	static final class Element {
		final Object thing;
		/** Its number in an id. */
		final int index;
		final boolean active;
		/** The middle of the part that can be seen. */
		final double aimX;
		final double aimY;
		private final Area area;

		private Element(Object thing, int index, boolean active, Area area, Area seen) {
			this.thing = thing;
			this.index = index;
			this.active = active;
			this.area = area;
			this.aimX = (seen.left + seen.right) / 2.0;
			this.aimY = (seen.top + seen.bottom) / 2.0;
		}
	}

	final List<Element> widgets = new ArrayList<>();
	final List<Element> slots = new ArrayList<>();
	int leftOut;

	private final Names names;
	private final Class<?> container;
	private final Class<?> widget;
	private final Class<?> textbox;
	private final Class<?> list;
	private final Class<?> row;
	private final Class<?> slot;
	private final Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
	private int visits;

	ScreenReader(Game game, Object screen) {
		names = game.names();
		container = game.type("container.class");
		widget = game.type("widget.class");
		textbox = game.type("textbox.class");
		list = game.type("list.class");
		row = game.type("row.class");
		slot = game.type("slot.class");
		int[] size = game.guiSize();
		Area window = new Area(0, 0, size[0], size[1]);
		children(screen, window, 0);
		Class<?> inventory = game.type("inventory.class");
		if (inventory.isInstance(screen)) safely(() -> slots(inventory, screen, window));
	}

	/** Throws if this version lacks a name that is needed here. */
	static void check(Game game) {
		Names names = game.names();
		String[] paths = {"container.children", "widget.text", "widget.x", "widget.y", "widget.width", "widget.height", "widget.active",
				"widget.visible", "textbox.value", "list.row_left", "list.row_width", "row.text", "inventory.left",
				"inventory.top", "inventory.slots", "slot.x", "slot.y", "slot.active", "slot.empty", "slot.item", "slot.name", "slot.count"};
		for (String path : paths) names.check(game.type(path.substring(0, path.indexOf('.')) + ".class"), path);
		names.checkCall(game.type("list.class"), "list.row_top", int.class);
		names.checkCall(game.type("list.class"), "list.row_bottom", int.class);
	}

	private interface Work {
		void run();
	}

	private void safely(Work work) {
		try {
			work.run();
		} catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
			leftOut++;
		}
	}

	/** For values a mod can break. */
	static <T> T orElse(T otherwise, Callable<T> value) {
		try {
			T found = value.call();
			return found == null ? otherwise : found;
		} catch (Exception | LinkageError | AssertionError | StackOverflowError e) {
			return otherwise;
		}
	}

	private int number(Class<?> type, Object thing, String key) {
		return (Integer) names.follow(type, thing, key);
	}

	private boolean flag(Class<?> type, Object thing, String key) {
		return (Boolean) names.follow(type, thing, key);
	}

	private Collection<?> childrenOf(Object parent) {
		Object children = names.follow(container, parent, "container.children");
		return children == null ? Collections.emptyList() : (Collection<?>) children;
	}

	private void children(Object parent, Area visible, int depth) {
		safely(() -> {
			Collection<?> children = childrenOf(parent);
			int done = 0;
			for (Object child : children) {
				if (visits >= MAX_VISITS) {
					leftOut += Math.max(1, children.size() - done);
					return;
				}
				visits++;
				done++;
				if (child != null && seen.add(child)) safely(() -> visit(child, visible, depth));
			}
		});
	}

	private void visit(Object child, Area visible, int depth) {
		if (depth > MAX_DEPTH) {
			leftOut++;
			return;
		}
		if (widget.isInstance(child)) {
			if (!flag(widget, child, "widget.visible")) return; // the game doesn't draw its children either
			safely(() -> add(widgets, widgets.size(), child, flag(widget, child, "widget.active"), areaOf(child), visible));
		}
		if (list.isInstance(child)) safely(() -> rows(child, visible, depth));
		else if (container.isInstance(child)) children(child, visible, depth + 1);
	}

	private Area areaOf(Object child) {
		int x = number(widget, child, "widget.x");
		int y = number(widget, child, "widget.y");
		return new Area(x, y, x + number(widget, child, "widget.width"), y + number(widget, child, "widget.height"));
	}

	private void add(List<Element> to, int index, Object thing, boolean active, Area area, Area visible) {
		Area seen = area.and(visible);
		if (!seen.isEmpty()) to.add(new Element(thing, index, active, area, seen));
	}

	/** Only the rows that show: the buttons in the others keep an old position, or none. */
	private void rows(Object parent, Area visible, int depth) {
		Area shown = areaOf(parent).and(visible);
		if (shown.isEmpty()) return;
		int left = number(list, parent, "list.row_left");
		int right = left + number(list, parent, "list.row_width");
		int index = 0;
		for (Object entry : childrenOf(parent)) {
			int top = (Integer) names.call(list, parent, "list.row_top", index);
			Area area = new Area(left, top, right, (Integer) names.call(list, parent, "list.row_bottom", index++));
			if (entry == null || area.and(shown).isEmpty()) continue;
			safely(() -> {
				boolean hasChildren = container.isInstance(entry) && !childrenOf(entry).isEmpty();
				if (row.isInstance(entry) || !hasChildren) add(widgets, widgets.size(), entry, true, area, shown);
			});
			if (container.isInstance(entry)) children(entry, shown, depth + 1);
		}
	}

	/** Numbered by their place in the list: the creative inventory gives several of them the index 0. */
	private void slots(Class<?> inventory, Object screen, Area window) {
		int left = number(inventory, screen, "inventory.left");
		int top = number(inventory, screen, "inventory.top");
		int[] index = {0};
		for (Object one : (Collection<?>) names.follow(inventory, screen, "inventory.slots")) {
			int number = index[0]++;
			if (one == null) continue;
			safely(() -> {
				if (!flag(slot, one, "slot.active")) return;
				int x = left + number(slot, one, "slot.x");
				int y = top + number(slot, one, "slot.y");
				add(slots, number, one, true, new Area(x, y, x + SLOT_SIZE, y + SLOT_SIZE), window);
			});
		}
	}

	static String text(Names names, Class<?> type, Object thing, String key) {
		return cut(orElse("", () -> (String) names.follow(type, thing, key)));
	}

	static String cut(String text) {
		return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) + "\u2026" : text;
	}

	String text(Element of) {
		if (widget.isInstance(of.thing)) return text(names, widget, of.thing, "widget.text");
		if (row.isInstance(of.thing)) return text(names, row, of.thing, "row.text");
		if (slot.isInstance(of.thing) && hasItem(of)) return text(names, slot, of.thing, "slot.name");
		return "";
	}

	private boolean hasItem(Element of) {
		return orElse(false, () -> !flag(slot, of.thing, "slot.empty"));
	}

	static Map<String, Object> describeFocused(Game game, Object thing) {
		Class<?> widget = game.type("widget.class");
		Class<?> textbox = game.type("textbox.class");
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put("type", Game.simpleName(thing.getClass()));
		entry.put("text", widget.isInstance(thing) ? text(game.names(), widget, thing, "widget.text") : "");
		if (textbox.isInstance(thing)) entry.put("value", text(game.names(), textbox, thing, "textbox.value"));
		return entry;
	}

	Map<String, Object> describeWidget(String id, Element of) {
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put("id", id);
		entry.put("type", Game.simpleName(of.thing.getClass()));
		entry.put("text", text(of));
		entry.put("x", of.area.left);
		entry.put("y", of.area.top);
		entry.put("width", of.area.right - of.area.left);
		entry.put("height", of.area.bottom - of.area.top);
		entry.put("active", of.active);
		if (textbox.isInstance(of.thing)) entry.put("value", text(names, textbox, of.thing, "textbox.value"));
		return entry;
	}

	Map<String, Object> describeSlot(String id, Element of) {
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put("id", id);
		entry.put("index", of.index);
		entry.put("x", of.area.left);
		entry.put("y", of.area.top);
		if (hasItem(of)) {
			String item = text(names, slot, of.thing, "slot.item");
			if (!item.isEmpty()) entry.put("item", item); // empty: a mod forgot to register it
			entry.put("name", text(of));
			entry.put("count", orElse(0, () -> number(slot, of.thing, "slot.count")));
		}
		return entry;
	}
}

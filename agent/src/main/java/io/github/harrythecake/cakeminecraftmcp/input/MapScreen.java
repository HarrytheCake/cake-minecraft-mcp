package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.Args;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import io.github.harrythecake.cakeminecraftmcp.core.Log;
import io.github.harrythecake.cakeminecraftmcp.game.Game;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * THROWAWAY TRIAL, 1.12.2 with MCP names only. A video on maps in item frames. The player carries copies of the maps, so the game itself
 * sends every changed part in each tick; this only paints the server's maps. A picture's number is painted where no camera sees it.
 */
public final class MapScreen {
	private static final int SIDE = 128, FIRST_ID = 900;
	static volatile MapScreen now;

	private final Game game;
	private final Object mc, server;
	private final ClassLoader loader;
	private int columns, rows, width, height, top;
	private java.nio.MappedByteBuffer video; // a whole song has 160 MB, which are not to be in the heap
	private int ticks, stride, pictures;
	private Object[] maps;

	private long start;
	private int tick;
	private CountDownLatch over;
	private final List<Long> frameTimes = new ArrayList<>(), work = new ArrayList<>(), lateness = new ArrayList<>(), serverTicks = new ArrayList<>();
	private long[] painted;
	private boolean[] seen;
	private int torn, lastSeen;
	private Throwable failure;

	private MapScreen(Game game) throws ReflectiveOperationException {
		this.game = game;
		mc = game.client();
		loader = mc.getClass().getClassLoader();
		server = mc.getClass().getMethod("getIntegratedServer").invoke(mc);
	}

	private Class<?> type(String name) throws ClassNotFoundException {
		return Class.forName("net.minecraft." + name, true, loader);
	}

	private static Field field(Class<?> type, String name) throws NoSuchFieldException {
		for (Class<?> one = type; one != null; one = one.getSuperclass()) {
			try {
				Field found = one.getDeclaredField(name);
				found.setAccessible(true);
				return found;
			} catch (NoSuchFieldException e) { // maybe further up
			}
		}
		throw new NoSuchFieldException(type + "." + name);
	}

	private static int whole(Map<String, Object> args, String name) {
		return (int) Args.number(args, name, null);
	}

	private <T> T onServer(Callable<T> work) throws Exception {
		FutureTask<T> task = new FutureTask<>(work);
		server.getClass().getMethod("addScheduledTask", Runnable.class).invoke(server, task);
		return task.get(60, TimeUnit.SECONDS);
	}

	private Object level() throws ReflectiveOperationException {
		return server.getClass().getMethod("getWorld", int.class).invoke(server, 0);
	}

	private Object player() throws ReflectiveOperationException {
		Object list = server.getClass().getMethod("getPlayerList").invoke(server);
		return ((List<?>) list.getClass().getMethod("getPlayers").invoke(list)).get(0);
	}

	private Object newMap(int id) throws ReflectiveOperationException {
		Class<?> type = type("world.storage.MapData");
		Object map = type.getConstructor(String.class).newInstance("map_" + id);
		field(type, "scale").setByte(map, (byte) 0);
		field(type, "trackingPosition").setBoolean(map, false); // no arrow for the player
		field(type, "xCenter").setInt(map, 1_000_000);
		type("world.World").getMethod("setData", String.class, type("world.storage.WorldSavedData")).invoke(level(), "map_" + id, map);
		return map;
	}

	private Object stack(int id) throws ReflectiveOperationException {
		Object item = field(type("init.Items"), "FILLED_MAP").get(null);
		return type("item.ItemStack").getConstructor(type("item.Item"), int.class, int.class).newInstance(item, 1, id);
	}

	private void carry(int slot, Object stack) throws ReflectiveOperationException {
		Object inventory = field(type("entity.player.EntityPlayer"), "inventory").get(player());
		inventory.getClass().getMethod("setInventorySlotContents", int.class, type("item.ItemStack")).invoke(inventory, slot, stack);
	}

	public static void addTo(Map<String, Operation> operations, Game game) {
		MapScreen[] screen = {null};
		operations.put("map_wall", args -> {
			game.change(() -> screen[0] = new MapScreen(game));
			return screen[0].build(args);
		});
		operations.put("map_play", args -> screen[0].play(args));
		operations.put("map_memory", args -> new MapScreen(game).memory(whole(args, "from"), whole(args, "to")));
	}

	private Map<String, Object> build(Map<String, Object> args) throws Exception {
		columns = whole(args, "columns");
		rows = whole(args, "rows");
		width = whole(args, "width");
		height = whole(args, "height");
		top = (rows * SIDE - height) / 2;
		int x = whole(args, "x"), y = whole(args, "y"), z = whole(args, "z");
		try (java.nio.channels.FileChannel file = java.nio.channels.FileChannel.open(Paths.get(Args.text(args, "file")))) {
			video = file.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, file.size());
		}
		pictures = video.capacity() / (width * height);
		maps = new Object[columns * rows];
		return onServer(() -> {
			Class<?> frame = type("entity.item.EntityItemFrame"), pos = type("util.math.BlockPos"), facing = type("util.EnumFacing");
			Object south = facing.getField("SOUTH").get(null), level = level();
			for (int i = 0; i < maps.length; i++) {
				maps[i] = newMap(FIRST_ID + i);
				Object at = pos.getConstructor(int.class, int.class, int.class).newInstance(x + i % columns, y + rows - 1 - i / columns, z);
				Object entity = frame.getConstructor(type("world.World"), pos, facing).newInstance(level, at, south);
				frame.getMethod("setDisplayedItem", type("item.ItemStack")).invoke(entity, stack(FIRST_ID + i));
				type("world.World").getMethod("spawnEntity", type("entity.Entity")).invoke(level, entity);
				carry(9 + i, stack(FIRST_ID + i));
			}
			paint(0); // so that the frames aren't empty before the start
			return Collections.singletonMap("pictures", (Object) pictures);
		});
	}

	private Map<String, Object> play(Map<String, Object> args) throws Exception {
		ticks = whole(args, "ticks");
		stride = whole(args, "stride");
		start = args.get("start") == null ? 0 : Long.parseLong((String) args.get("start"));
		tick = 0;
		torn = 0;
		lastSeen = -1;
		int count = pictures / stride;
		painted = new long[count];
		seen = new boolean[count];
		for (List<?> one : new List<?>[] {frameTimes, work, lateness, serverTicks}) one.clear();
		over = new CountDownLatch(1);
		long begin = System.nanoTime();
		game.change(() -> now = this);
		boolean ended = over.await(20 + count * ticks / 10, TimeUnit.SECONDS);
		now = null;
		double seconds = (System.nanoTime() - begin) / 1e9;
		Map<String, Object> result = new LinkedHashMap<>();
		int shown = 0;
		for (boolean one : seen) if (one) shown++;
		result.put("ended", ended);
		result.put("failure", failure == null ? null : failure.toString());
		result.put("pictures", count);
		result.put("pictures_seen", shown);
		result.put("frames_with_parts_of_two_pictures", torn);
		result.put("frames", frameTimes.size());
		result.put("frames_a_second", frameTimes.size() / seconds);
		result.put("seconds", seconds);
		List<Long> gaps = new ArrayList<>();
		for (int i = 1; i < frameTimes.size(); i++) gaps.add(frameTimes.get(i) - frameTimes.get(i - 1));
		result.put("frame_gap_ms", spread(gaps));
		result.put("from_painted_to_seen_ms", spread(lateness));
		result.put("painting_ms", spread(work));
		result.put("server_tick_ms", spread(serverTicks));
		return result;
	}

	/** The game looks for the block in the crosshair once a tick with 1, and before each frame with less. */
	static void sees(float part) {
		MapScreen screen = now;
		if (screen == null) return;
		try {
			if (part == 1f) screen.tick();
			else screen.frame();
		} catch (Throwable t) {
			screen.failure = t;
			Log.line("map_play: " + t);
			now = null;
			screen.over.countDown();
		}
	}

	private void tick() throws ReflectiveOperationException {
		if (System.nanoTime() < start - 10_000_000) return;
		int at = tick++;
		if (at % ticks != 0) return;
		int picture = at / ticks;
		if (picture >= painted.length + 1) { // one more, so that the last one is seen
			now = null;
			over.countDown();
			return;
		}
		if (picture == painted.length) return;
		Runnable paint = () -> {
			try {
				long begin = System.nanoTime();
				paint(picture);
				work.add(System.nanoTime() - begin);
				int count = (Integer) server.getClass().getMethod("getTickCounter").invoke(server);
				serverTicks.add(((long[]) field(server.getClass(), "tickTimeArray").get(server))[(count + 99) % 100]);
			} catch (ReflectiveOperationException e) {
				failure = e;
			}
		};
		painted[picture] = System.nanoTime();
		server.getClass().getMethod("addScheduledTask", Runnable.class).invoke(server, paint);
	}

	private void paint(int picture) throws ReflectiveOperationException {
		int start = picture * stride * width * height;
		Field colors = field(maps[0].getClass(), "colors");
		Method changed = maps[0].getClass().getMethod("updateMapData", int.class, int.class);
		for (int i = 0; i < maps.length; i++) {
			byte[] to = (byte[]) colors.get(maps[i]);
			int left = i % columns * SIDE, above = i / columns * SIDE;
			for (int row = 0; row < SIDE; row++) {
				int from = above + row - top;
				if (from < 0 || from >= height) continue;
				((java.nio.Buffer) video).position(start + from * width + left);
				video.get(to, row * SIDE, SIDE);
			}
			int mark = mark(i);
			to[mark] = (byte) (4 + picture % 100); // 4 to 103 are colours
			to[mark + 1] = (byte) (4 + picture / 100);
			changed.invoke(maps[i], 0, 0);
			changed.invoke(maps[i], SIDE - 1, SIDE - 1);
		}
	}

	/** In the row that is furthest from the picture. */
	private int mark(int map) {
		return map / columns == 0 ? 0 : (SIDE - 1) * SIDE;
	}

	private void frame() throws ReflectiveOperationException {
		long time = System.nanoTime();
		frameTimes.add(time);
		Object world = field(mc.getClass(), "world").get(mc);
		Method load = type("item.ItemMap").getMethod("loadMapData", int.class, type("world.World"));
		int first = -1;
		boolean same = true;
		for (int i = 0; i < maps.length; i++) {
			Object map = load.invoke(null, FIRST_ID + i, world);
			byte[] colors = map == null ? null : (byte[]) field(map.getClass(), "colors").get(map);
			int picture = colors == null ? -1 : colors[mark(i)] - 4 + (colors[mark(i) + 1] - 4) * 100;
			if (i == 0) first = picture;
			same &= picture == first;
		}
		if (!same) {
			torn++;
		} else if (first >= 0 && first < seen.length && !seen[first] && painted[first] != 0 && first > lastSeen) {
			seen[first] = true;
			lastSeen = first;
			lateness.add(time - painted[first]);
		}
	}

	/** The other way: a map for each picture. Gives the player 27 at a time until the game has all, then counts the memory. */
	private Map<String, Object> memory(int from, int to) throws Exception {
		Method load = type("item.ItemMap").getMethod("loadMapData", int.class, type("world.World"));
		Object world = field(mc.getClass(), "world").get(mc);
		long begin = System.nanoTime();
		for (int first = from; first < to; first += 27) {
			int at = first, end = Math.min(to, first + 27);
			onServer(() -> {
				for (int id = at; id < end; id++) {
					newMap(id);
					carry(9 + id - at, stack(id));
				}
				return null;
			});
			for (int tries = 0; tries < 400; tries++) {
				Thread.sleep(10);
				boolean all = game.onMainThread(() -> {
					for (int id = at; id < end; id++) if (load.invoke(null, id, world) == null) return false;
					return true;
				});
				if (all) break;
				if (tries == 399) throw new IllegalStateException("map " + at + " never came");
			}
		}
		double seconds = (System.nanoTime() - begin) / 1e9;
		System.gc();
		Thread.sleep(500);
		System.gc();
		Runtime java = Runtime.getRuntime();
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("maps", to);
		result.put("seconds", seconds);
		result.put("used_mb", (java.totalMemory() - java.freeMemory()) >> 20);
		result.put("most_mb", java.maxMemory() >> 20);
		return result;
	}

	private static Map<String, Object> spread(List<Long> nanos) {
		Map<String, Object> result = new LinkedHashMap<>();
		if (nanos.isEmpty()) return result;
		long[] sorted = nanos.stream().mapToLong(n -> n).sorted().toArray();
		result.put("half", Math.round(sorted[sorted.length / 2] / 1e5) / 10.0);
		result.put("nine_of_ten", Math.round(sorted[sorted.length * 9 / 10] / 1e5) / 10.0);
		result.put("most", Math.round(sorted[sorted.length - 1] / 1e5) / 10.0);
		return result;
	}
}

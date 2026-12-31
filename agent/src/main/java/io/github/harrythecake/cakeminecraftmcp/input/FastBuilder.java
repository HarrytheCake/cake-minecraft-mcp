package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.Args;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import io.github.harrythecake.cakeminecraftmcp.core.Log;
import io.github.harrythecake.cakeminecraftmcp.game.Game;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * THROWAWAY TRIAL, 1.12.2 with MCP names only. Builds one picture after the other, each a layer in front of the one before, while
 * the camera keeps its direction. Each block is a raycast from the eyes and the game's own rightClickMouse(), many in one tick.
 * It works in getMouseOver, which the game calls once a tick with 1 and once a frame with less: so the outline can follow too.
 */
public final class FastBuilder {
	static volatile FastBuilder now;

	private final Game game;
	private final Object mc;
	private final ClassLoader loader;
	private final List<String> frames;
	private final int width, height, x0, y0, ticks, buildTicks;
	private final double distance;
	/** The front layer's z. The next one comes at z + 1, on the player's side. */
	private int z;
	private final int[] order;
	private final CountDownLatch over = new CountDownLatch(1);

	private final long start;
	private int tick;
	private int from, to;
	private long placed, missed, repaired, switches, drawn;
	private String firstMiss;
	private Throwable failure;
	private final List<Long> work = new ArrayList<>(), begins = new ArrayList<>(), server = new ArrayList<>(), pictures = new ArrayList<>();

	private final Object player, world, up;
	private final Method rayTrace, rightClick, hitPos, posX, posY, posZ, setPosition;
	private final Field mouseOver, hitSide, hitType, currentItem;
	private final Constructor<?> vec, position, hitOn;
	private final Method isAir;
	private final Object south;

	private FastBuilder(Game game, Map<String, Object> args) throws ReflectiveOperationException {
		this.game = game;
		mc = game.client();
		loader = mc.getClass().getClassLoader();
		frames = new ArrayList<>();
		for (Object one : (List<?>) args.get("frames")) frames.add((String) one);
		width = whole(args, "width");
		height = whole(args, "height");
		x0 = whole(args, "x");
		y0 = whole(args, "y");
		z = whole(args, "z");
		ticks = whole(args, "ticks");
		buildTicks = whole(args, "build_ticks");
		distance = Args.number(args, "distance", 13.0);
		start = args.get("start") == null ? 0 : Long.parseLong((String) args.get("start"));
		order = outsideIn();
		player = field(mc.getClass(), "player").get(mc);
		world = field(mc.getClass(), "world").get(mc);
		Class<?> vecType = type("util.math.Vec3d"), hit = type("util.math.RayTraceResult"), pos = type("util.math.BlockPos"), entity = type("entity.Entity");
		vec = vecType.getConstructor(double.class, double.class, double.class);
		position = pos.getConstructor(int.class, int.class, int.class);
		Class<?> facing = type("util.EnumFacing");
		hitOn = hit.getConstructor(vecType, facing, pos);
		south = field(facing, "SOUTH").get(null);
		isAir = type("world.World").getMethod("isAirBlock", pos);
		rayTrace = type("world.World").getMethod("rayTraceBlocks", vecType, vecType);
		rightClick = mc.getClass().getDeclaredMethod("rightClickMouse");
		rightClick.setAccessible(true);
		mouseOver = field(mc.getClass(), "objectMouseOver");
		hitSide = field(hit, "sideHit");
		hitType = field(hit, "typeOfHit");
		hitPos = hit.getMethod("getBlockPos");
		posX = pos.getMethod("getX");
		posY = pos.getMethod("getY");
		posZ = pos.getMethod("getZ");
		setPosition = entity.getMethod("setPosition", double.class, double.class, double.class);
		Object inventory = field(type("entity.player.EntityPlayer"), "inventory").get(player);
		currentItem = field(inventory.getClass(), "currentItem");
		up = inventory;
	}

	private static int whole(Map<String, Object> args, String name) {
		return (int) Args.number(args, name, null);
	}

	private Class<?> type(String name) throws ClassNotFoundException {
		return Class.forName("net.minecraft." + name, false, loader);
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

	/** A block in front hides what lies behind it further from the middle, so the edges come first. */
	private int[] outsideIn() {
		Integer[] cells = new Integer[width * height];
		for (int i = 0; i < cells.length; i++) cells[i] = i;
		Arrays.sort(cells, (a, b) -> Double.compare(fromMiddle(b), fromMiddle(a)));
		return Arrays.stream(cells).mapToInt(i -> i).toArray();
	}

	private double fromMiddle(int cell) {
		return Math.abs(cell % width - (width - 1) / 2.0) + Math.abs(cell / width - (height - 1) / 2.0);
	}

	public static void addTo(Map<String, Operation> operations, Game game) {
		operations.put("fast_build", args -> {
			FastBuilder builder = game.change(() -> {
				FastBuilder one = new FastBuilder(game, args);
				one.stand();
				now = one;
				return one;
			});
			long limit = 20 + builder.frames.size() * builder.ticks / 5;
			boolean ended = builder.over.await(limit, TimeUnit.SECONDS);
			now = null;
			Thread.sleep(1500); // the server may still be placing
			return builder.result(ended);
		});
		operations.put("reach", args -> {
			double reach = Args.number(args, "blocks", null);
			game.change(() -> {
				Object server = game.client().getClass().getMethod("getIntegratedServer").invoke(game.client());
				Runnable set = () -> {
					try {
						Object list = server.getClass().getMethod("getPlayerList").invoke(server);
						for (Object one : (List<?>) list.getClass().getMethod("getPlayers").invoke(list)) {
							Object manager = field(one.getClass(), "interactionManager").get(one);
							manager.getClass().getMethod("setBlockReachDistance", double.class).invoke(manager, reach);
						}
					} catch (ReflectiveOperationException e) {
						Log.line("reach: " + e);
					}
				};
				server.getClass().getMethod("addScheduledTask", Runnable.class).invoke(server, set);
				return null;
			});
			Thread.sleep(1000);
			Object controller = field(game.client().getClass(), "playerController").get(game.client());
			Map<String, Object> result = new LinkedHashMap<>();
			result.put("client_reach", controller.getClass().getMethod("getBlockReachDistance").invoke(controller));
			return result;
		});
	}

	/** True: the game's own look for the block in the crosshair is left out. */
	static boolean looks(float part) {
		FastBuilder builder = now;
		if (builder == null) return false;
		try {
			if (part == 1f) builder.tick();
			else builder.outline(part);
			return true;
		} catch (Throwable t) {
			builder.failure = t;
			Log.line("fast_build: " + t);
			now = null;
			builder.over.countDown();
			return false;
		}
	}

	private void tick() throws ReflectiveOperationException {
		long begin = System.nanoTime();
		if (begin < start - 10_000_000) return;
		begins.add(begin);
		Object integrated = mc.getClass().getMethod("getIntegratedServer").invoke(mc);
		int count = (Integer) integrated.getClass().getMethod("getTickCounter").invoke(integrated);
		server.add(((long[]) field(integrated.getClass(), "tickTimeArray").get(integrated))[(count + 99) % 100]);
		int frame = tick / ticks, part = tick % ticks;
		if (frame >= frames.size()) {
			now = null;
			over.countDown();
			return;
		}
		if (part == 0) {
			z++;
			stand();
		}
		String picture = frames.get(frame);
		from = Math.min(order.length, part * order.length / buildTicks);
		to = Math.min(order.length, (part + 1) * order.length / buildTicks);
		for (int i = from; i < to; i++) place(order[i], picture.charAt(order[i]) - '0');
		from = to;
		to = Math.min(order.length, (part + 2) * order.length / buildTicks);
		tick++;
		outline(0);
		work.add(System.nanoTime() - begin);
	}

	private void stand() throws ReflectiveOperationException {
		double x = x0 + width / 2.0, y = y0 + height / 2.0 - 1.62, at = z + 1 + distance;
		field(field(player.getClass(), "capabilities").get(player).getClass(), "isFlying").set(field(player.getClass(), "capabilities").get(player), true);
		setPosition.invoke(player, x, y, at);
		String[] names = {"prevPosX", "prevPosY", "prevPosZ", "lastTickPosX", "lastTickPosY", "lastTickPosZ"};
		double[] places = {x, y, at};
		for (int i = 0; i < 6; i++) field(player.getClass(), names[i]).setDouble(player, places[i % 3]);
		for (String one : new String[] {"motionX", "motionY", "motionZ"}) field(player.getClass(), one).setDouble(player, 0);
		for (String one : new String[] {"rotationYaw", "prevRotationYaw"}) field(player.getClass(), one).setFloat(player, 180);
		for (String one : new String[] {"rotationPitch", "prevRotationPitch"}) field(player.getClass(), one).setFloat(player, 0);
	}

	/** What the player would see at the middle of this cell, with the row 0 at the top. Behind it is the layer before, one further away. */
	private Object look(int cell) throws ReflectiveOperationException {
		double ex = x0 + width / 2.0, ey = y0 + height / 2.0, ez = z + 1 + distance;
		double x = x0 + cell % width + 0.5, y = y0 + height - 1 - cell / width + 0.5, face = z;
		double more = 1.01; // a little into the block
		return rayTrace.invoke(world, vec.newInstance(ex, ey, ez), vec.newInstance(ex + (x - ex) * more, ey + (y - ey) * more, ez + (face - ez) * more));
	}

	/** Blocks that the server took back leave a hole, and nothing holds in front of it: so the layers behind are filled first. */
	private void repair(int cell, int x, int y) throws ReflectiveOperationException {
		int frame = tick / ticks, back = 0;
		while (back < Math.min(frame, 12) && (Boolean) isAir.invoke(world, position.newInstance(x, y, z - 1 - back))) back++;
		for (; back > 0; back--) {
			click(hitOn.newInstance(vec.newInstance(x + 0.5, y + 0.5, (double) (z - back)), south, position.newInstance(x, y, z - 1 - back)), frames.get(frame - back).charAt(cell) - '0');
			repaired++;
		}
	}

	private void click(Object hit, int slot) throws ReflectiveOperationException {
		if (currentItem.getInt(up) != slot) {
			currentItem.setInt(up, slot);
			switches++;
		}
		mouseOver.set(mc, hit);
		rightClick.invoke(mc);
	}

	private void place(int cell, int slot) throws ReflectiveOperationException {
		int x = x0 + cell % width, y = y0 + height - 1 - cell / width;
		if ((Boolean) isAir.invoke(world, position.newInstance(x, y, z - 1))) repair(cell, x, y);
		Object hit = look(cell);
		Object pos = hit == null ? null : hitPos.invoke(hit);
		if (pos == null || (Integer) posX.invoke(pos) != x || (Integer) posY.invoke(pos) != y || (Integer) posZ.invoke(pos) != z - 1 || !hitSide.get(hit).toString().equals("south")) {
			missed++;
			if (firstMiss == null) firstMiss = "tick " + tick + ", cell " + cell + ": " + hit;
			return;
		}
		click(hit, slot);
		placed++;
	}

	/** Before each frame: the outline on one of the blocks that the next tick builds on, so more of them are seen than ticks. */
	private void outline(float part) throws ReflectiveOperationException {
		if (part > 0) {
			drawn++;
			pictures.add(System.nanoTime());
		}
		int next = to > from ? order[Math.min(to - 1, from + (int) (part * (to - from)))] : order[order.length - 1];
		Object hit = look(next);
		mouseOver.set(mc, hit);
	}

	/** Reads every layer back from the server's own world. */
	private Map<String, Object> result(boolean ended) throws Exception {
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("ended", ended);
		result.put("failure", failure == null ? null : failure + " / " + failure.getCause());
		result.put("ticks", tick);
		result.put("placed", placed);
		result.put("missed", missed);
		result.put("repaired", repaired);
		result.put("first_miss", firstMiss);
		result.put("switches", switches);
		double seconds = begins.size() < 2 ? 0 : (begins.get(begins.size() - 1) - begins.get(0)) / 1e9;
		result.put("seconds", seconds);
		result.put("ticks_a_second", begins.size() < 2 ? 0 : (begins.size() - 1) / seconds);
		List<Long> gaps = new ArrayList<>();
		for (int i = 1; i < begins.size(); i++) gaps.add(begins.get(i) - begins.get(i - 1));
		result.put("tick_gap_ms", spread(gaps));
		result.put("own_work_ms", spread(work));
		result.put("server_tick_ms", spread(server));
		result.put("frames_a_second", seconds == 0 ? 0 : drawn / seconds);
		List<Long> between = new ArrayList<>();
		for (int i = 1; i < pictures.size(); i++) between.add(pictures.get(i) - pictures.get(i - 1));
		result.put("frame_gap_ms", spread(between));
		int[] right = {0, 0};
		String[] wrong = {null};
		Object integrated = mc.getClass().getMethod("getIntegratedServer").invoke(mc);
		CountDownLatch read = new CountDownLatch(1);
		Runnable check = () -> {
			try {
				Object level = integrated.getClass().getMethod("getWorld", int.class).invoke(integrated, 0);
				Constructor<?> pos = type("util.math.BlockPos").getConstructor(int.class, int.class, int.class);
				Method state = type("world.World").getMethod("getBlockState", type("util.math.BlockPos"));
				int first = z - (Math.min(tick, frames.size() * ticks) - 1) / ticks;
				for (int f = 0; f < frames.size(); f++) {
					for (int cell = 0; cell < width * height; cell++) {
						String found = state.invoke(level, pos.newInstance(x0 + cell % width, y0 + height - 1 - cell / width, first + f)).toString();
						boolean ok = found.contains(frames.get(f).charAt(cell) == '1' ? "snow" : "black");
						right[ok ? 0 : 1]++;
						if (!ok && wrong[0] == null) wrong[0] = "picture " + f + ", cell " + cell + ": " + found;
					}
				}
			} catch (ReflectiveOperationException e) {
				wrong[0] = e.toString();
			} finally {
				read.countDown();
			}
		};
		integrated.getClass().getMethod("addScheduledTask", Runnable.class).invoke(integrated, check);
		result.put("read_back", read.await(100, TimeUnit.SECONDS));
		result.put("right_in_the_world", right[0]);
		result.put("wrong_in_the_world", right[1]);
		result.put("first_wrong", wrong[0]);
		result.put("last_layer", z);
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

package stagetrial;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CopperBulbBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** THROWAWAY TRIAL: a video on a wall of copper bulbs, each switched by a redstone pulse. Singleplayer dev client only. */
@Mod("stage_trial")
public class StageTrial {
	static final int W = 32, H = 18, N = W * H;
	static volatile BlockPos corner; // of the top left bulb
	static volatile boolean[][] pictures;
	static volatile int current = -1;
	static int ticksEach, tick, mixed, frames, last;
	static long moved;
	static long[] set;
	static boolean[] seen;
	static final List<BlockPos> pulsed = new ArrayList<>();
	static final List<Long> times = new ArrayList<>(), late = new ArrayList<>(), work = new ArrayList<>(), server = new ArrayList<>();

	public StageTrial() {
		NeoForge.EVENT_BUS.register(this);
	}

	/** "nanoseconds@file": the first picture comes at that System.nanoTime(). */
	static volatile long start;

	static String startOf(String name) {
		int at = name.indexOf('@');
		start = at < 0 ? 0 : Long.parseLong(name.substring(0, at));
		return name.substring(at + 1);
	}

	static boolean waits() {
		return start != 0 && System.nanoTime() < start - 20_000_000;
	}

	static volatile boolean lamps;
	static final boolean[] powered = new boolean[N];
	static final BlockState OFF = Blocks.BLACK_CONCRETE.defaultBlockState(), ON = Blocks.REDSTONE_BLOCK.defaultBlockState();

	/** The player places a layer of redstone blocks, then a layer of lamps, from the edges to the middle. In the client's ticks. */
	static final int LAYER = 24, PAUSE = 4;
	static final Integer[] ORDER = new Integer[N];
	static volatile int building = -1;
	static BlockPos next;

	static {
		for (int i = 0; i < N; i++) ORDER[i] = i;
		Arrays.sort(ORDER, java.util.Comparator.comparingDouble(i -> -Math.abs(i % W - (W - 1) / 2.0) - Math.abs(i / W - (H - 1) / 2.0)));
	}

	@SubscribeEvent
	public void beat(net.neoforged.neoforge.client.event.ClientTickEvent.Pre e) {
		Beat.client(Minecraft.getInstance(), "timer");
	}

	@SubscribeEvent
	public void place(net.neoforged.neoforge.client.event.ClientTickEvent.Post e) {
		Minecraft mc = Minecraft.getInstance();
		if (lamps) mc.getToasts().clear();
		if (building < 0) return;
		int now = building++, layer = now / (LAYER + PAUSE), part = now % (LAYER + PAUSE);
		if (layer > 1) {
			building = -1;
			next = null;
			mc.options.hideGui = true;
			int lit = 0, blocks = 0;
			for (int i = 0; i < N; i++) {
				Level world = mc.getSingleplayerServer().overworld();
				if (world.getBlockState(at(i)).is(Blocks.REDSTONE_LAMP) && world.getBlockState(at(i)).getValue(RedstoneLampBlock.LIT)) lit++;
				if (world.getBlockState(at(i).north()).is(Blocks.REDSTONE_BLOCK)) blocks++;
			}
			try {
				Files.writeString(Path.of("stage-built.txt"), lit + " lit lamps, " + blocks + " redstone blocks");
			} catch (java.io.IOException ex) {
				throw new RuntimeException(ex);
			}
			return;
		}
		if (part >= LAYER) return;
		mc.player.getInventory().selected = layer;
		for (int n = part * N / LAYER; n < (part + 1) * N / LAYER; n++) {
			BlockPos behind = at(ORDER[n]).offset(0, 0, layer - 2);
			mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(behind).add(0, 0, 0.5), Direction.SOUTH, behind, false));
			next = behind;
		}
		mc.player.swing(InteractionHand.MAIN_HAND);
	}

	@SubscribeEvent
	public void outline(RenderLevelStageEvent e) {
		BlockPos at = next;
		if (at == null || e.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
		Vec3 eye = e.getCamera().getPosition();
		var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
		LevelRenderer.renderLineBox(e.getPoseStack(), buffers.getBuffer(RenderType.lines()), new AABB(at.south()).inflate(0.01).move(-eye.x, -eye.y, -eye.z), 0, 0, 0, 1);
		buffers.endBatch(RenderType.lines());
	}

	/** A lamp needs 4 ticks to go off, so the block behind it goes early. */
	static void step(Level world, boolean[][] all, int t) {
		int p = Math.min(t / ticksEach, all.length - 1), soon = Math.min((t + 3) / ticksEach, all.length - 1);
		for (int i = 0; i < N; i++) {
			BlockPos at = at(i);
			if (all[p][i] && !powered[i] && !world.getBlockState(at).getValue(RedstoneLampBlock.LIT)) {
				world.setBlock(at.north(), ON, 3);
				powered[i] = true;
				moved++;
			}
			if (powered[i] && !all[soon][i]) {
				world.setBlock(at.north(), OFF, 3);
				powered[i] = false;
				moved++;
			}
		}
	}

	static BlockPos at(int i) {
		return corner.offset(i % W, -(i / W), 0);
	}

	@SubscribeEvent
	public void commands(RegisterCommandsEvent e) {
		e.getDispatcher().register(Commands.literal("stage")
				.then(Commands.literal("lamps").executes(c -> {
					ServerPlayer player = c.getSource().getPlayerOrException();
					Level world = player.level();
					pictures = null;
					lamps = true;
					Arrays.fill(powered, true);
					corner = new BlockPos(player.getBlockX() - W / 2, player.getBlockY() + H + 2, player.getBlockZ() - 13);
					for (int x = -4; x < W + 4; x++) for (int y = -3; y < H + 3; y++) world.setBlock(corner.offset(x, -y, -2), Blocks.GRAY_CONCRETE.defaultBlockState(), 2);
					player.getAttribute(Attributes.BLOCK_INTERACTION_RANGE).setBaseValue(64);
					player.getInventory().setItem(0, new ItemStack(Items.REDSTONE_BLOCK, 64));
					player.getInventory().setItem(1, new ItemStack(Items.REDSTONE_LAMP, 64));
					player.getAbilities().flying = true;
					player.onUpdateAbilities();
					player.connection.teleport(corner.getX() + W / 2.0, corner.getY() + 1 - H / 2.0 - player.getEyeHeight(), corner.getZ() + 1 + 12.5, 180, 0);
					Minecraft.getInstance().execute(() -> Minecraft.getInstance().options.hideGui = false);
					return 1;
				}))
				.then(Commands.literal("go").executes(c -> {
					building = 0;
					return 1;
				}))
				.then(Commands.literal("build").executes(c -> {
					ServerPlayer player = c.getSource().getPlayerOrException();
					Level world = player.level();
					pictures = null;
					lamps = false;
					corner = new BlockPos(player.getBlockX() - W / 2, player.getBlockY() + H + 2, player.getBlockZ() - 13);
					for (int i = 0; i < N; i++) world.setBlock(at(i), Blocks.WAXED_COPPER_BULB.defaultBlockState(), 2);
					double x = corner.getX() + W / 2.0, middle = corner.getY() + 1 - H / 2.0, eye = player.getEyeHeight();
					int floor = (int) Math.round(middle - eye);
					double away = H / 2.0 / Math.tan(Math.toRadians(35)) + 1;
					BlockPos under = BlockPos.containing(x, floor - 1, corner.getZ() + away);
					for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) world.setBlock(under.offset(dx, 0, dz), Blocks.BARRIER.defaultBlockState(), 2);
					player.getAbilities().flying = true;
					player.onUpdateAbilities();
					player.connection.teleport(x, middle - eye, corner.getZ() + 1 + 12.6, 180, 0);
					Minecraft.getInstance().execute(() -> Minecraft.getInstance().options.hideGui = true);
					return 1;
				}))
				.then(Commands.literal("play").then(Commands.argument("ticks", IntegerArgumentType.integer(2)).then(Commands.argument("file", StringArgumentType.greedyString()).executes(c -> {
					try {
						byte[] file = Files.readAllBytes(Path.of(startOf(StringArgumentType.getString(c, "file"))));
						boolean[][] all = new boolean[file.length / N][N];
						for (int i = 0; i < file.length; i++) all[i / N][i % N] = file[i] != 0;
						ticksEach = IntegerArgumentType.getInteger(c, "ticks");
						set = new long[all.length];
						seen = new boolean[all.length];
						mixed = frames = tick = last = 0;
						moved = 0;
						current = -1;
						for (List<?> one : List.of(times, late, work, server)) one.clear();
						pictures = all;
						return 1;
					} catch (java.io.IOException ex) {
						throw new RuntimeException(ex);
					}
				})))));
	}

	@SubscribeEvent
	public void server(ServerTickEvent.Pre e) {
		Beat.server(e.getServer());
		boolean[][] all = pictures;
		if (all == null || waits()) return;
		MinecraftServer game = e.getServer();
		Level world = game.overworld();
		server.add(game.getTickTimesNanos()[(game.getTickCount() + 99) % 100]);
		for (BlockPos one : pulsed) world.setBlock(one, Blocks.AIR.defaultBlockState(), 3); // the pulse ends one tick later
		pulsed.clear();
		int now = tick++, picture = now / ticksEach;
		if (lamps && picture < all.length) {
			long start = System.nanoTime();
			step(world, all, now);
			work.add(System.nanoTime() - start);
			if (now % ticksEach == 0) {
				set[picture] = start;
				current = picture;
			}
			return;
		}
		if (now % ticksEach != 0 || picture == all.length) return;
		if (picture > all.length) {
			pictures = null;
			write(all.length);
			return;
		}
		long begin = System.nanoTime();
		for (int i = 0; i < N; i++) {
			BlockPos at = at(i);
			if (world.getBlockState(at).getValue(CopperBulbBlock.LIT) == all[picture][i]) continue;
			// Real redstone behind the bulb. It would reach the bulbs next to it only if it touched them, and it doesn't
			world.setBlock(at.north(), Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
			pulsed.add(at.north());
			moved++;
		}
		work.add(System.nanoTime() - begin);
		set[picture] = begin;
		current = picture;
	}

	@SubscribeEvent
	public void frame(RenderFrameEvent.Pre e) {
		boolean[][] all = pictures;
		if (all == null || current < 0) return;
		long time = System.nanoTime();
		times.add(time);
		frames++;
		boolean[] now = new boolean[N];
		for (int i = 0; i < N; i++) {
			BlockState state = Minecraft.getInstance().level.getBlockState(at(i));
			if (!(state.is(Blocks.REDSTONE_LAMP) || state.getBlock() instanceof CopperBulbBlock)) {
				mixed++;
				return;
			}
			now[i] = state.getValue(BlockStateProperties.LIT);
		}
		for (int p = Math.min(current, all.length - 1); p >= Math.max(0, last - 1); p--) {
			if (!Arrays.equals(now, all[p])) continue;
			if (!seen[p]) late.add(time - set[p]);
			seen[p] = true;
			last = p;
			return;
		}
		mixed++;
	}

	static String spread(List<Long> given, int skip) {
		long[] all = given.stream().skip(skip).mapToLong(n -> n).sorted().toArray();
		if (all.length == 0) return "null";
		return String.format(Locale.ROOT, "{\"half\": %.1f, \"nine_of_ten\": %.1f, \"most\": %.1f}", all[all.length / 2] / 1e6, all[all.length * 9 / 10] / 1e6, all[all.length - 1] / 1e6);
	}

	static String unseen() {
		StringBuilder all = new StringBuilder();
		for (int i = 0; i < seen.length; i++) if (!seen[i]) all.append(i).append(' ');
		return all.toString();
	}

	static void write(int count) {
		int shown = 0;
		for (boolean one : seen) if (one) shown++;
		List<Long> gaps = new ArrayList<>();
		for (int i = 1; i < times.size(); i++) gaps.add(times.get(i) - times.get(i - 1));
		double seconds = (times.get(times.size() - 1) - times.get(0)) / 1e9;
		String text = String.format(Locale.ROOT, "{\"unseen\": \"" + unseen() + "\", \"pictures\": %d, \"pictures_seen\": %d, \"mixed_frames\": %d, \"frames\": %d, \"seconds\": %.2f, \"frames_a_second\": %.1f, \"changes\": %d, "
				+ "\"frame_gap_ms\": %s, \"set_to_seen_ms\": %s, \"setting_ms\": %s, \"server_tick_ms\": %s}", count, shown, mixed, frames, seconds, frames / seconds, moved,
				spread(gaps, 5), spread(late, 0), spread(work, 0), spread(server, 1));
		try {
			Files.write(Paths.get("stage-result.json"), text.getBytes("UTF-8"));
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
	}
}

package stagetrial;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.block.BlockTrapDoor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/** THROWAWAY TRIAL: a video on trapdoors or sheep. Singleplayer dev client only. */
@Mod(modid = "stage_trial", name = "Stage trial", version = "0")
public class StageTrial {
	static final int W = 32, H = 18, N = W * H;

	interface Stage {
		void build(World world, EntityPlayerMP player);

		void set(World world, int i, boolean white);

		/** As the player's side of the game has it, or null if it's missing there. */
		Boolean shows(World world, int i);
	}

	/** Seen from above: north is up. Closed is light, open is the black under it. */
	static class Trapdoors implements Stage {
		final int x0, y0, z0;

		Trapdoors(int x0, int y0, int z0) {
			this.x0 = x0;
			this.y0 = y0;
			this.z0 = z0;
		}

		BlockPos at(int i) {
			return new BlockPos(x0 + i % W, y0 + 1, z0 + i / W);
		}

		@Override
		public void build(World world, EntityPlayerMP player) {
			for (int x = -3; x < W + 3; x++) for (int z = -3; z < H + 3; z++) world.setBlockState(new BlockPos(x0 + x, y0, z0 + z), Blocks.CONCRETE.getStateFromMeta(15), 2);
			for (int i = 0; i < N; i++) set(world, i, true);
			BlockPos under = new BlockPos(x0 + W / 2, y0 + 32, z0 + H / 2);
			for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) world.setBlockState(under.add(x, 0, z), Blocks.BARRIER.getDefaultState(), 2);
			player.connection.setPlayerLocation(x0 + W / 2.0, y0 + 33, z0 + H / 2.0, 180, 90);
		}

		@Override
		public void set(World world, int i, boolean white) {
			IBlockState door = Blocks.IRON_TRAPDOOR.getDefaultState().withProperty(BlockTrapDoor.FACING, i / W < H / 2 ? EnumFacing.SOUTH : EnumFacing.NORTH).withProperty(BlockTrapDoor.OPEN, !white);
			world.setBlockState(at(i), door, 2);
		}

		@Override
		public Boolean shows(World world, int i) {
			IBlockState state = world.getBlockState(at(i));
			return state.getBlock() == Blocks.IRON_TRAPDOOR ? !state.getValue(BlockTrapDoor.OPEN) : null;
		}
	}

	/** A wall of floating sheep, 0.75 blocks apart. */
	static class Sheep implements Stage {
		static final double GAP = 0.75;
		final double x0, y0, z0;
		final boolean faces;
		final List<EntitySheep> all = new ArrayList<>();
		final int[] ids = new int[N];

		Sheep(double x0, double y0, double z0, boolean faces) {
			this.x0 = x0;
			this.y0 = y0;
			this.z0 = z0;
			this.faces = faces;
		}

		@Override
		public void build(World world, EntityPlayerMP player) {
			world.getGameRules().setOrCreateGameRule("maxEntityCramming", "0");
			for (Entity old : new ArrayList<>(world.loadedEntityList)) if (old instanceof EntitySheep) old.setDead();
			for (int x = -4; x < W; x++) for (int y = -4; y < H; y++) world.setBlockState(new BlockPos(x0 + x, y0 + y, z0 - 3), Blocks.CONCRETE.getStateFromMeta(15), 2);
			float yaw = faces ? 0 : 180; // the player looks north
			for (int i = 0; i < N; i++) {
				EntitySheep sheep = new EntitySheep(world);
				sheep.setPositionAndRotation(x0 + (i % W + 0.5) * GAP, y0 + (H - 1 - i / W) * GAP, z0, yaw, 0);
				sheep.rotationYawHead = sheep.renderYawOffset = sheep.prevRotationYawHead = sheep.prevRenderYawOffset = yaw;
				sheep.setNoAI(true);
				sheep.setNoGravity(true);
				sheep.setSilent(true);
				sheep.setEntityInvulnerable(true);
				sheep.enablePersistence();
				sheep.setFleeceColor(EnumDyeColor.WHITE);
				world.spawnEntity(sheep);
				all.add(sheep);
				ids[i] = sheep.getEntityId();
			}
			double x = x0 + W * GAP / 2, middle = y0 + H * GAP / 2 + 0.3; // the body is above the feet
			double away = H * GAP / 2 / Math.tan(Math.toRadians(15)) + 0.7;
			int floor = (int) Math.round(middle - 1.62);
			BlockPos under = new BlockPos(x, floor - 1, z0 + away);
			for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) world.setBlockState(under.add(dx, 0, dz), Blocks.BARRIER.getDefaultState(), 2);
			player.connection.setPlayerLocation(x, floor, z0 + away, 180, (float) Math.toDegrees(Math.atan2(floor + 1.62 - middle, away)));
		}

		@Override
		public void set(World world, int i, boolean white) {
			all.get(i).setFleeceColor(white ? EnumDyeColor.WHITE : EnumDyeColor.BLACK);
		}

		@Override
		public Boolean shows(World world, int i) {
			Entity sheep = world.getEntityByID(ids[i]);
			return sheep instanceof EntitySheep ? (Boolean) (((EntitySheep) sheep).getFleeceColor() == EnumDyeColor.WHITE) : null;
		}
	}

	/** Lamps that the fast builder placed, with its redstone blocks right behind them. A lamp needs 4 ticks to go off, so its block goes early. */
	static class Lamps implements Stage {
		static final IBlockState OFF = Blocks.CONCRETE.getStateFromMeta(15), ON = Blocks.REDSTONE_BLOCK.getDefaultState();
		final int x0, y0, z0;
		final boolean[] powered = new boolean[N];

		Lamps(int x0, int y0, int z0) {
			this.x0 = x0;
			this.y0 = y0;
			this.z0 = z0;
		}

		BlockPos at(int i) {
			return new BlockPos(x0 + i % W, y0 + H - 1 - i / W, z0);
		}

		@Override
		public void build(World world, EntityPlayerMP player) {
			int lamps = 0, blocks = 0;
			for (int i = 0; i < N; i++) {
				if (world.getBlockState(at(i)).getBlock() == Blocks.LIT_REDSTONE_LAMP) lamps++;
				if (world.getBlockState(at(i).north()).getBlock() == Blocks.REDSTONE_BLOCK) blocks++;
				powered[i] = true;
			}
			built = lamps + " lit lamps, " + blocks + " redstone blocks";
		}

		/** Before each tick t; picture p begins at tick p * ticksEach. */
		void step(World world, boolean[][] all, int t) {
			int p = Math.min(t / ticksEach, all.length - 1), soon = Math.min((t + 3) / ticksEach, all.length - 1);
			for (int i = 0; i < N; i++) {
				BlockPos at = at(i);
				if (all[p][i] && !powered[i] && world.getBlockState(at).getBlock() != Blocks.LIT_REDSTONE_LAMP) {
					world.setBlockState(at.north(), ON, 3);
					powered[i] = true;
					moved++;
				}
				if (powered[i] && !all[soon][i]) {
					world.setBlockState(at.north(), OFF, 3);
					powered[i] = false;
					moved++;
				}
			}
		}

		@Override
		public void set(World world, int i, boolean white) {
		}

		@Override
		public Boolean shows(World world, int i) {
			net.minecraft.block.Block block = world.getBlockState(at(i)).getBlock();
			return block == Blocks.LIT_REDSTONE_LAMP ? Boolean.TRUE : block == Blocks.REDSTONE_LAMP ? Boolean.FALSE : null;
		}
	}

	/** Every picture is a wall of its own that already stands in the world. The player goes from one to the next with the real /tp. */
	static class Walls implements Stage {
		static final int HIGH = 12, UP = 20, AWAY = 16;
		static final double DISTANCE = 11.25;
		final int x0, y0, z0;
		final boolean[][] all;

		Walls(int x0, int y0, int z0, boolean[][] all) {
			this.x0 = x0;
			this.y0 = y0;
			this.z0 = z0;
			this.all = all;
		}

		/** Up one column, down the next. */
		int bottom(int p) {
			int row = p % HIGH;
			return y0 + UP * (p / HIGH % 2 == 0 ? row : HIGH - 1 - row);
		}

		int depth(int p) {
			return z0 - p / HIGH * AWAY;
		}

		@Override
		public void build(World world, EntityPlayerMP player) {
			long begin = System.nanoTime();
			for (int p = 0; p < all.length; p++)
				for (int i = 0; i < N; i++)
					world.setBlockState(new BlockPos(x0 + i % W, bottom(p) + H - 1 - i / W, depth(p)), (all[p][i] ? Blocks.SNOW : Blocks.COAL_BLOCK).getDefaultState(), 2);
			built = all.length + " walls in " + (System.nanoTime() - begin) / 1000000 + " ms";
			player.capabilities.isFlying = true;
			player.sendPlayerAbilities();
			go(player.getServer(), 0);
		}

		void go(MinecraftServer game, int p) {
			game.getCommandManager().executeCommand(game, String.format(Locale.ROOT, "tp @p %.2f %.2f %.2f 180 0", x0 + W / 2.0, bottom(p) + H / 2.0 - 1.62, depth(p) + 1 + DISTANCE));
		}

		@Override
		public void set(World world, int i, boolean white) {
		}

		@Override
		public Boolean shows(World world, int i) {
			EntityPlayer player = Minecraft.getMinecraft().player;
			int z = (int) Math.round(player.posZ - 1 - DISTANCE), y = y0 + UP * (int) Math.round((player.posY + 1.62 - H / 2.0 - y0) / UP);
			net.minecraft.block.Block block = world.getBlockState(new BlockPos(x0 + i % W, y + H - 1 - i / W, z)).getBlock();
			return block == Blocks.SNOW ? Boolean.TRUE : block == Blocks.COAL_BLOCK ? Boolean.FALSE : null;
		}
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

	static volatile Stage stage;
	static volatile String built = "";
	static volatile boolean[][] pictures;
	static volatile int current = -1;
	static int ticksEach, tick, mixed, frames, last;
	static long moved;
	static long[] set;
	static boolean[] seen;
	static final List<Long> times = new ArrayList<>(), late = new ArrayList<>(), work = new ArrayList<>(), server = new ArrayList<>();

	@Mod.EventHandler
	public void init(FMLInitializationEvent e) {
		MinecraftForge.EVENT_BUS.register(this);
	}

	@Mod.EventHandler
	public void starting(FMLServerStartingEvent e) {
		e.registerServerCommand(new CommandBase() {
			@Override
			public String getName() {
				return "stage";
			}

			@Override
			public String getUsage(ICommandSender sender) {
				return "/stage build trapdoors|sheep-back|sheep-face, /stage play ticks file";
			}

			@Override
			public void execute(MinecraftServer game, ICommandSender sender, String[] args) {
				EntityPlayerMP player = (EntityPlayerMP) sender;
				if (args[0].equals("fov")) {
					Minecraft.getMinecraft().addScheduledTask(() -> Minecraft.getMinecraft().gameSettings.fovSetting = Float.parseFloat(args[1]));
				} else if (args[0].equals("hud")) {
					Minecraft.getMinecraft().addScheduledTask(() -> Minecraft.getMinecraft().gameSettings.hideGUI = args[1].equals("off"));
				} else if (args[0].equals("lamps") || args[0].equals("walls")) {
					pictures = null;
					int x = Integer.parseInt(args[1]), y = Integer.parseInt(args[2]), z = Integer.parseInt(args[3]);
					try {
						Stage next = args[0].equals("lamps") ? new Lamps(x, y, z) : new Walls(x, y, z, read(args[4]));
						next.build(player.world, player);
						stage = next;
						Files.write(Paths.get("stage-built.txt"), built.getBytes("UTF-8"));
					} catch (java.io.IOException e) {
						throw new RuntimeException(e);
					}
					Minecraft.getMinecraft().addScheduledTask(() -> Minecraft.getMinecraft().gameSettings.hideGUI = true);
				} else if (args[0].equals("build")) {
					pictures = null;
					Stage next = args[1].equals("trapdoors") ? new Trapdoors((int) player.posX - W / 2, 5, (int) player.posZ - H / 2)
							: new Sheep((int) player.posX - 12, 12, (int) player.posZ - 12, args[1].equals("sheep-face"));
					next.build(player.world, player);
					stage = next;
					Minecraft.getMinecraft().addScheduledTask(() -> {
						Minecraft.getMinecraft().gameSettings.fovSetting = 30;
						Minecraft.getMinecraft().gameSettings.hideGUI = true;
					});
				} else {
					try {
						boolean[][] all = read(startOf(args[2]));
						ticksEach = Integer.parseInt(args[1]);
						set = new long[all.length];
						seen = new boolean[all.length];
						mixed = frames = tick = last = 0;
						moved = 0;
						current = -1;
						for (List<?> one : Arrays.asList(times, late, work, server)) one.clear();
						pictures = all;
					} catch (java.io.IOException e) {
						throw new RuntimeException(e);
					}
				}
			}
		});
	}

	static boolean[][] read(String name) throws java.io.IOException {
		byte[] file = Files.readAllBytes(Paths.get(name));
		boolean[][] all = new boolean[file.length / N][N];
		for (int i = 0; i < file.length; i++) all[i / N][i % N] = file[i] != 0;
		return all;
	}

	private long[][] volumes; // System.nanoTime(), master volume in thousandths
	private int clientTicks, nextVolume;

	/** The game's own volume slider, moved at given moments of the song: cake-volume.txt has "nanoTime:thousandths ..." */
	@SubscribeEvent
	public void volume(TickEvent.ClientTickEvent e) {
		if (e.phase != TickEvent.Phase.START) return;
		if (volumes == null && ++clientTicks % 10 == 0 && Files.exists(Paths.get("cake-volume.txt"))) {
			try {
				String text = new String(Files.readAllBytes(Paths.get("cake-volume.txt")), "UTF-8").trim();
				volumes = Arrays.stream(text.split(" ")).map(one -> new long[] {Long.parseLong(one.split(":")[0]), Long.parseLong(one.split(":")[1])}).toArray(long[][]::new);
			} catch (java.io.IOException problem) {
				throw new RuntimeException(problem);
			}
		}
		while (volumes != null && nextVolume < volumes.length && System.nanoTime() >= volumes[nextVolume][0]) {
			Minecraft.getMinecraft().gameSettings.setSoundLevel(net.minecraft.util.SoundCategory.MASTER, volumes[nextVolume++][1] / 1000f);
		}
	}

	@SubscribeEvent
	public void server(TickEvent.ServerTickEvent e) {
		boolean[][] all = pictures;
		if (e.phase != TickEvent.Phase.START || all == null || waits()) return;
		MinecraftServer game = FMLCommonHandler.instance().getMinecraftServerInstance();
		server.add(game.tickTimeArray[(game.getTickCounter() + 99) % 100]);
		int now = tick++, picture = now / ticksEach;
		if (stage instanceof Lamps && picture < all.length) {
			long start = System.nanoTime();
			((Lamps) stage).step(game.getWorld(0), all, now);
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
		if (stage instanceof Walls) ((Walls) stage).go(game, picture);
		else for (int i = 0; i < N; i++) {
			if (picture > 0 && all[picture][i] == all[picture - 1][i]) continue;
			stage.set(game.getWorld(0), i, all[picture][i]);
			moved++;
		}
		work.add(System.nanoTime() - begin);
		set[picture] = begin;
		current = picture;
	}

	@SubscribeEvent
	public void frame(TickEvent.RenderTickEvent e) {
		boolean[][] all = pictures;
		if (e.phase != TickEvent.Phase.START || all == null || current < 0) return;
		if (stage instanceof Walls) { // the game would slide the camera from the old place to the new one for a tick
			EntityPlayer player = Minecraft.getMinecraft().player;
			player.lastTickPosX = player.prevPosX = player.posX;
			player.lastTickPosY = player.prevPosY = player.posY;
			player.lastTickPosZ = player.prevPosZ = player.posZ;
		}
		long time = System.nanoTime();
		times.add(time);
		frames++;
		boolean[] now = new boolean[N];
		for (int i = 0; i < N; i++) {
			Boolean one = stage.shows(Minecraft.getMinecraft().world, i);
			if (one == null) {
				mixed++;
				return;
			}
			now[i] = one;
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

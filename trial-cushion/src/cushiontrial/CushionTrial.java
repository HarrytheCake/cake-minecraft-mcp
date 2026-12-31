package cushiontrial;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.decoration.Cushion;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;

/** THROWAWAY TRIAL: a video on 576 cushions, seen from above. Asked through the file cushion-ask.txt: "build mono|mix" or "play ticks file". */
public class CushionTrial {
	static final int W = 32, H = 18, N = W * H, FLOOR = -40;
	static final DyeColor[] LIGHT = {DyeColor.WHITE, DyeColor.YELLOW, DyeColor.WHITE, DyeColor.PINK, DyeColor.WHITE, DyeColor.LIGHT_BLUE, DyeColor.WHITE, DyeColor.LIME};
	static final DyeColor[] DARK = {DyeColor.BLACK, DyeColor.BLUE, DyeColor.BLACK, DyeColor.PURPLE, DyeColor.BLACK, DyeColor.BROWN, DyeColor.BLACK, DyeColor.GREEN};
	static final Path ASK = Path.of("cushion-ask.txt");
	static final List<Cushion> all = new ArrayList<>();
	static volatile int[] ids;
	static boolean mix;
	static volatile boolean[][] pictures;
	static volatile int current = -1;
	static int ticksEach, tick, mixed, frames, last;
	static long moved;
	static long[] set;
	static boolean[] seen;
	static final List<Long> times = new ArrayList<>(), late = new ArrayList<>(), work = new ArrayList<>(), ticks = new ArrayList<>();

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

	static DyeColor colour(int i, boolean light) {
		int kind = mix ? (i * 0x9E3779B1 >>> 20) % 8 : 0;
		return (light ? LIGHT : DARK)[kind];
	}

	public static void server(MinecraftServer game) {
		Beat.server(game);
		try {
			if (Files.exists(ASK) && !game.getPlayerList().getPlayers().isEmpty()) {
				String[] asked = Files.readString(ASK).trim().split(" ", 3);
				Files.delete(ASK);
				if (asked[0].equals("build")) build(game, asked[1].equals("mix"));
				else play(Integer.parseInt(asked[1]), Path.of(startOf(asked[2])));
			}
			step(game);
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	static void build(MinecraftServer game, boolean colourful) {
		pictures = null;
		mix = colourful;
		ServerLevel world = game.overworld();
		ServerPlayer player = game.getPlayerList().getPlayers().getFirst();
		for (Cushion old : all) old.discard();
		all.clear();
		int x0 = player.getBlockX() - W / 2, z0 = player.getBlockZ() - H / 2;
		for (int x = -3; x < W + 3; x++) for (int z = -3; z < H + 3; z++) world.setBlock(new BlockPos(x0 + x, FLOOR, z0 + z), Blocks.CONCRETE.black().defaultBlockState(), 2);
		int[] made = new int[N];
		for (int i = 0; i < N; i++) {
			Cushion one = new Cushion(EntityTypes.CUSHION, world);
			one.snapTo(x0 + i % W + 0.5, FLOOR + 1, z0 + i / W + 0.5, 0, 0);
			one.setColor(colour(i, true));
			one.setSilent(true);
			world.addFreshEntity(one);
			all.add(one);
			made[i] = one.getId();
		}
		ids = made;
		BlockPos under = new BlockPos(x0 + W / 2, FLOOR + 36, z0 + H / 2);
		for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) world.setBlock(under.offset(x, 0, z), Blocks.BARRIER.defaultBlockState(), 2);
		player.connection.teleport(x0 + W / 2.0, FLOOR + 37, z0 + H / 2.0 + 1, 180, 90);
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			mc.options.fov().set(30);
			if (!mc.gui.hud.isHidden()) mc.gui.hud.toggle();
		});
	}

	static void play(int each, Path name) throws IOException {
		byte[] file = Files.readAllBytes(name);
		boolean[][] video = new boolean[file.length / N][N];
		for (int i = 0; i < file.length; i++) video[i / N][i % N] = file[i] != 0;
		ticksEach = each;
		set = new long[video.length];
		seen = new boolean[video.length];
		mixed = frames = tick = last = 0;
		moved = 0;
		current = -1;
		for (List<?> one : List.of(times, late, work, ticks)) one.clear();
		pictures = video;
	}

	static void step(MinecraftServer game) throws IOException {
		boolean[][] video = pictures;
		if (video == null || waits()) return;
		ticks.add(game.getTickTimesNanos()[(game.getTickCount() + 99) % 100]);
		int now = tick++, picture = now / ticksEach;
		if (now % ticksEach != 0 || picture == video.length) return;
		if (picture > video.length) {
			pictures = null;
			write(video.length);
			return;
		}
		long begin = System.nanoTime();
		for (int i = 0; i < N; i++) {
			DyeColor wanted = colour(i, video[picture][i]);
			if (all.get(i).getColor() == wanted) continue;
			all.get(i).setColor(wanted);
			moved++;
		}
		work.add(System.nanoTime() - begin);
		set[picture] = begin;
		current = picture;
	}

	public static void frame() {
		boolean[][] video = pictures;
		int now = current;
		if (video == null || now < 0 || Minecraft.getInstance().level == null) return;
		long time = System.nanoTime();
		times.add(time);
		frames++;
		DyeColor[] shown = new DyeColor[N];
		for (int i = 0; i < N; i++) {
			if (!(Minecraft.getInstance().level.getEntity(ids[i]) instanceof Cushion one)) {
				mixed++;
				return;
			}
			shown[i] = one.getColor();
		}
		for (int p = Math.min(now, video.length - 1); p >= Math.max(0, last - 1); p--) {
			boolean same = true;
			for (int i = 0; i < N && same; i++) same = shown[i] == colour(i, video[p][i]);
			if (!same) continue;
			if (!seen[p]) late.add(time - set[p]);
			seen[p] = true;
			last = p;
			return;
		}
		mixed++;
	}

	static String spread(List<Long> given, int skip) {
		long[] sorted = given.stream().skip(skip).mapToLong(n -> n).sorted().toArray();
		if (sorted.length == 0) return "null";
		return String.format(Locale.ROOT, "{\"half\": %.1f, \"nine_of_ten\": %.1f, \"most\": %.1f}", sorted[sorted.length / 2] / 1e6, sorted[sorted.length * 9 / 10] / 1e6, sorted[sorted.length - 1] / 1e6);
	}

	static void write(int count) throws IOException {
		int shown = 0;
		for (boolean one : seen) if (one) shown++;
		List<Long> gaps = new ArrayList<>();
		for (int i = 1; i < times.size(); i++) gaps.add(times.get(i) - times.get(i - 1));
		double seconds = (times.getLast() - times.getFirst()) / 1e9;
		Files.writeString(Path.of("stage-result.json"), String.format(Locale.ROOT, "{\"pictures\": %d, \"pictures_seen\": %d, \"mixed_frames\": %d, \"frames\": %d, \"seconds\": %.2f, \"frames_a_second\": %.1f, \"changes\": %d, "
				+ "\"frame_gap_ms\": %s, \"set_to_seen_ms\": %s, \"setting_ms\": %s, \"server_tick_ms\": %s}", count, shown, mixed, frames, seconds, frames / seconds, moved,
				spread(gaps, 5), spread(late, 0), spread(work, 0), spread(ticks, 1)));
	}
}

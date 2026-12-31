package stagetrial;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;

/** THROWAWAY TRIAL: what Tempo does in 1.12.2, with the game's own tick rate. cake-tempo.txt: "18.4 [shift ms]". The server's ticks come at whole multiples of a tick, the client's between them. */
final class Beat {
	private static final Path FILE = Path.of("cake-tempo.txt");
	private static double rate, tick;
	private static volatile double shift;
	private static Field next, timer, residual;
	private static int ticks, counted;
	private static long slot;
	private static double sum, worst;

	private Beat() {
	}

	private static Field field(Class<?> type, String name) throws NoSuchFieldException {
		Field found = type.getDeclaredField(name);
		found.setAccessible(true);
		return found;
	}

	private static void read() {
		try {
			String[] words = Files.readString(FILE).trim().split("\\s+");
			if (words.length == 3 && words[2].equals("ms")) shift = Double.parseDouble(words[1]);
			if (rate == 0) {
				rate = Double.parseDouble(words[0]);
				tick = 1000 / rate;
			}
		} catch (IOException | NumberFormatException e) { // not there, or being written
		}
	}

	private static double late(double more) {
		double late = (System.nanoTime() / 1e6 - shift - more + 10 * tick) % tick;
		return late > tick / 2 ? late - tick : late;
	}

	static void server(MinecraftServer game) {
		if (ticks++ % 10 == 0) read();
		if (rate == 0) return;
		try {
			if (next == null) next = field(MinecraftServer.class, "nextTickTimeNanos");
			if (Math.abs(game.tickRateManager().tickrate() - rate) > 0.01) game.tickRateManager().setTickRate((float) rate);
			// The game's own waiting is only good to 16 ms here. So it comes that much too early, and the rest is waited exactly. A late tick is caught up
			double now = System.nanoTime() / 1e6;
			if (slot == 0 || now - (slot * tick + shift) > 20 * tick) slot = (long) Math.floor((now - shift) / tick);
			slot++;
			double due = slot * tick + shift;
			while (System.nanoTime() / 1e6 < due) Thread.onSpinWait();
			next.setLong(game, Util.getNanos() + (long) ((due + tick - 16 - System.nanoTime() / 1e6) * 1e6));
			double late = System.nanoTime() / 1e6 - due;
			counted++;
			sum += Math.abs(late);
			worst = Math.max(worst, Math.abs(late));
			if (ticks % 200 != 0) return;
			Files.writeString(Path.of("cake-tempo.log"), String.format(Locale.ROOT, "tick %d: on the average %.2f ms from the grid, at most %.1f ms%n", ticks, sum / counted, worst),
					StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			sum = worst = counted = 0;
		} catch (ReflectiveOperationException | IOException e) {
			throw new RuntimeException(e);
		}
	}

	/** At the beginning of each client tick. */
	static void client(Minecraft mc, String name) {
		if (rate == 0) return;
		try {
			if (timer == null) {
				timer = field(Minecraft.class, name);
				residual = field(timer.getType(), "deltaTickResidual");
			}
			Object clock = timer.get(mc);
			double late = late(12); // early in the tick: the server's waiting for the next one begins 16 ms before it, and what comes then is a tick late
			residual.setFloat(clock, residual.getFloat(clock) + (float) (Math.max(-1, Math.min(1, 0.06 * late)) / tick));
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
	}
}

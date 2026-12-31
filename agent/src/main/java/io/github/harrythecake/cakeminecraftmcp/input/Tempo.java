package io.github.harrythecake.cakeminecraftmcp.input;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

/**
 * THROWAWAY TRIAL, 1.12.2 with MCP names only: another number of ticks a second, from the file cake-tempo.txt in the run folder. The game's two clocks
 * run slower or faster, and the server's is moved a little until its ticks come at whole multiples of a tick since the PC's start, in every game the same.
 */
final class Tempo {
	private static final Path FILE = Paths.get("cake-tempo.txt");
	private static final double RATE = read();
	private static final double TICK = 1000 / RATE;
	private static double ahead, clientAhead;
	private static double last;
	private static int ticks, counted;
	private static double sum, worst;
	private static volatile double shift = 0; // ms, the file's second number: this game's ticks come so much later than the others'

	private Tempo() {
	}

	private static double read() {
		try {
			return new File("cake-tempo.txt").isFile() ? Double.parseDouble(new String(Files.readAllBytes(FILE), StandardCharsets.UTF_8).trim().split("\\s+")[0]) : 20;
		} catch (IOException e) {
			return 20;
		}
	}

	private static void readShift() {
		try {
			String[] words = new String(Files.readAllBytes(FILE), StandardCharsets.UTF_8).trim().split("\\s+");
			if (words.length == 3 && words[2].equals("ms")) shift = Double.parseDouble(words[1]); // "ms" shows that it is written to the end
		} catch (IOException | NumberFormatException e) { // it is being written: next time
		}
	}

	static boolean isOn() {
		return RATE != 20;
	}

	private static double now() {
		return System.nanoTime() / 1e6; // on Windows the same in every process
	}

	static long server() {
		return (long) (now() * RATE / 20 + ahead);
	}

	static long client() {
		return (long) (now() * RATE / 20 + clientAhead);
	}

	/** On the client's thread, at the beginning of each tick, which comes with a picture: they are kept in the middle between two of the server's. */
	static void clientTicked() {
		double late = (now() - shift + 10 * TICK - TICK / 2 - 8) % TICK; // 8: half a picture
		if (late > TICK / 2) late -= TICK;
		clientAhead += Math.max(-1, Math.min(1, 0.06 * late));
	}

	/** On the server's thread, at the beginning of each tick. */
	static void ticked() {
		double now = now();
		double late = (now - shift + 10 * TICK) % TICK;
		if (late > TICK / 2) late -= TICK;
		boolean catchesUp = now - last < TICK / 2;
		last = now;
		if (catchesUp) return;
		ahead += Math.max(-4, Math.min(4, 0.3 * (late - 1)));
		counted++;
		sum += Math.abs(late - 1);
		worst = Math.max(worst, Math.abs(late - 1));
		if (++ticks % 10 == 0) readShift();
		if (ticks % 200 != 0) return;
		String line = String.format(Locale.ROOT, "tick %d: on the average %.2f ms from the grid, at most %.1f ms%n", ticks, sum / counted, worst);
		sum = worst = counted = 0;
		try {
			Files.write(Paths.get("cake-tempo.log"), line.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException e) { // only a note
		}
	}
}

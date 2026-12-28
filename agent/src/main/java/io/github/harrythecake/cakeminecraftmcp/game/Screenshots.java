package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.Args;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.Log;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import javax.imageio.ImageIO;

/** Pictures taken by the game's own function, so they work with OpenGL and Vulkan and when the window is covered. */
public final class Screenshots {
	private static final long LIMIT_MS = 10_000;
	/** Long enough for a new frame at 4 FPS: the picture shows the last frame, which may be older than the screen. */
	private static final long NEW_FRAME_MS = 250;
	private static final long PNG_START = 0x89504E470D0A1A0AL;
	private static final long PNG_END = 0x49454E44AE426082L; // "IEND" and its checksum

	private final Game game;
	private final Callable<int[]> windowSize;
	private final File folder;
	private final String gameId;
	private final long limitMs;
	private int number;

	public Screenshots(Game game, Callable<int[]> windowSize, File folder, String gameId) {
		this(game, windowSize, folder, gameId, LIMIT_MS);
	}

	Screenshots(Game game, Callable<int[]> windowSize, File folder, String gameId, long limitMs) {
		this.game = game;
		this.windowSize = windowSize;
		this.folder = folder;
		this.gameId = gameId;
		this.limitMs = limitMs;
	}

	/** With max_size and a picture whose longer side is bigger, the result also has a smaller copy. */
	public synchronized Map<String, Object> take(Map<String, Object> args) {
		int maxSize = (int) Args.number(args, "max_size", (double) Integer.MAX_VALUE);
		if (maxSize < 1) throw Args.bad("max_size must be at least 1.");
		File file;
		File small;
		do {
			String name = "bridge-" + gameId + "-" + ++number;
			file = new File(new File(folder, "screenshots"), name + ".png");
			small = new File(file.getParentFile(), name + "-small.png");
		} while (file.exists() || small.exists());
		String name = file.getName();

		sleep(NEW_FRAME_MS);
		game.act(() -> {
			int[] size = windowSize.call();
			if (size[0] <= 0 || size[1] <= 0) throw failed("The game's window is minimised.");
			grab(name, size);
			return null;
		});

		long end = System.nanoTime() + limitMs * 1_000_000;
		while (true) { // newer versions write the file on another thread
			int[] size = finishedPng(file);
			if (size != null) {
				Map<String, Object> result = new LinkedHashMap<>();
				result.put("path", file.getAbsolutePath());
				result.put("width", size[0]);
				result.put("height", size[1]);
				if (Math.max(size[0], size[1]) > maxSize) {
					shrink(file, small, maxSize);
					result.put("small", small.getAbsolutePath());
				}
				return result;
			}
			if (System.nanoTime() > end) throw failed("The game wrote no picture within " + limitMs + " ms. Its log may say why.");
			sleep(20);
		}
	}

	private static void shrink(File file, File small, int maxSize) {
		try {
			BufferedImage big = ImageIO.read(file);
			if (big != null && ImageIO.write(SmallerPicture.of(big, maxSize), "png", small)) return;
			Log.line("screenshot: this Java can't read or write PNG");
		} catch (IOException e) {
			Log.line("screenshot: " + e);
		}
		throw failed("The picture was taken, but no smaller copy could be written. See the game's log, or leave max_size out.");
	}

	private static BridgeError failed(String why) {
		return new BridgeError("SCREENSHOT_FAILED", why);
	}

	private static void sleep(long ms) {
		try {
			Thread.sleep(ms);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw failed("The bridge is closing.");
		}
	}

	/** Throws if the names of this version don't lead to the game's function. Runs nothing of the game. */
	public void check() {
		function();
	}

	private void grab(String name, int[] size) throws IllegalAccessException {
		Method function = function();
		String[] words = words();
		Object[] args = new Object[words.length];
		for (int i = 0; i < words.length; i++) args[i] = argument(words[i], name, size);
		try {
			function.invoke(null, args);
		} catch (InvocationTargetException e) {
			throw Names.unchecked(e.getCause());
		}
	}

	private String[] words() {
		return game.names().get("screenshot.args").split(",");
	}

	private Method function() {
		String[] words = words();
		Class<?>[] given = new Class<?>[words.length];
		for (int i = 0; i < words.length; i++) given[i] = type(words[i]);

		String owner = game.names().get("screenshot.class");
		String name = game.names().get("screenshot.method");
		try {
			Class<?> type = Class.forName(owner, false, game.client().getClass().getClassLoader());
			for (Method m : type.getMethods()) {
				if (m.getName().equals(name) && fits(m.getParameterTypes(), given)) return Names.open(m);
			}
		} catch (ClassNotFoundException e) {
			throw new BridgeError(Names.MISSING, "There is no " + owner + " in this game.");
		}
		throw new BridgeError(Names.MISSING, owner + "." + name + " doesn't take " + String.join(", ", words) + ".");
	}

	private Class<?> type(String word) {
		switch (word) {
			case "folder": return File.class;
			case "name": return String.class;
			case "width": case "height": case "one": return int.class;
			case "callback": return Consumer.class;
			case "target": return game.names().check(game.client().getClass(), "screenshot.target");
			default: throw new BridgeError(Names.MISSING, "Unknown word in screenshot.args: " + word);
		}
	}

	private Object argument(String word, String name, int[] size) {
		switch (word) {
			case "folder": return folder;
			case "name": return name;
			case "width": return size[0];
			case "height": return size[1];
			case "one": return 1;
			case "callback": return (Consumer<Object>) message -> {};
			default: {
				Object target = game.names().follow(game.client(), "screenshot.target");
				if (target == null) throw failed("The game has drawn nothing yet.");
				return target;
			}
		}
	}

	private static boolean fits(Class<?>[] wanted, Class<?>[] given) {
		if (wanted.length != given.length) return false;
		for (int i = 0; i < wanted.length; i++) {
			if (!wanted[i].isAssignableFrom(given[i])) return false;
		}
		return true;
	}

	/** Width and height, or null while the file isn't complete. */
	private static int[] finishedPng(File file) {
		try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
			if (in.length() < 45 || in.readLong() != PNG_START) return null;
			in.seek(16);
			int[] size = {in.readInt(), in.readInt()};
			in.seek(in.length() - 8);
			return in.readLong() == PNG_END ? size : null;
		} catch (IOException e) { // not there yet, or still locked by the game
			return null;
		}
	}
}

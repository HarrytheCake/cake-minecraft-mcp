package net.minecraft.client;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.imageio.ImageIO;

/** Writes a 40×30 picture, black on the left and white on the right, in two halves, as slowly as a test wants. */
public class PictureWriter {
	public static final List<String> CALLS = new ArrayList<>();
	/** Before each half; below 0 the picture never appears. */
	public static long delayMs;

	public static Object take(File folder, String name, String call) {
		CALLS.add(call + " " + Thread.currentThread().getName());
		new Thread(() -> write(new File(new File(folder, "screenshots"), name))).start();
		return "saved";
	}

	private static void write(File file) {
		if (delayMs < 0) return;
		try {
			ByteArrayOutputStream png = new ByteArrayOutputStream();
			BufferedImage picture = new BufferedImage(40, 30, BufferedImage.TYPE_INT_ARGB); // the game's have an alpha channel too
			for (int i = 0; i < 40 * 30; i++) picture.setRGB(i % 40, i / 40, i % 40 < 20 ? 0xFF000000 : 0xFFFFFFFF);
			ImageIO.write(picture, "png", png);
			byte[] bytes = png.toByteArray();
			Thread.sleep(delayMs);
			file.getParentFile().mkdirs();
			try (FileOutputStream out = new FileOutputStream(file)) {
				out.write(Arrays.copyOf(bytes, 30));
				out.flush();
				Thread.sleep(delayMs);
				out.write(bytes, 30, bytes.length - 30);
			}
		} catch (IOException | InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}
}

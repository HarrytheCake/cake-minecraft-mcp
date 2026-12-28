package io.github.harrythecake.cakeminecraftmcp.game;

import java.awt.image.BufferedImage;

/**
 * Makes a picture smaller without a toolkit or a display. Each new pixel is the average of the area it covers, so the
 * game's thin letters stay readable at any size.
 */
final class SmallerPicture {
	private SmallerPicture() {}

	/** The longer side of the result has this many pixels, and must have had more. */
	static BufferedImage of(BufferedImage big, int longerSide) {
		int width = big.getWidth();
		int height = big.getHeight();
		double scale = longerSide / (double) Math.max(width, height);
		int newWidth = Math.max(1, (int) Math.round(width * scale));
		int newHeight = Math.max(1, (int) Math.round(height * scale));
		float[][] columns = shares(width, newWidth);
		float[][] rows = shares(height, newHeight);
		float[][] sums = new float[newHeight + 1][(newWidth + 1) * 3]; // red, green, blue; one pixel more than needed on each side
		int[] line = new int[width];
		for (int y = 0; y < height; y++) {
			big.getRGB(0, y, width, 1, line, 0, width);
			float[] narrow = new float[(newWidth + 1) * 3];
			for (int x = 0; x < width; x++) {
				int to = x * newWidth / width * 3;
				for (int color = 0; color < 3; color++) {
					int value = line[x] >> 16 - 8 * color & 0xFF;
					narrow[to + color] += value * columns[x][0];
					narrow[to + 3 + color] += value * columns[x][1];
				}
			}
			int to = y * newHeight / height;
			for (int i = 0; i < narrow.length; i++) {
				sums[to][i] += narrow[i] * rows[y][0];
				sums[to + 1][i] += narrow[i] * rows[y][1];
			}
		}
		BufferedImage small = new BufferedImage(newWidth, newHeight, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < newHeight; y++) {
			for (int x = 0; x < newWidth; x++) {
				int pixel = 0;
				for (int color = 0; color < 3; color++) pixel = pixel << 8 | Math.min(255, Math.round(sums[y][x * 3 + color]));
				small.setRGB(x, y, pixel);
			}
		}
		return small;
	}

	/** For each old line: how much of a new one it fills, in the new one it begins in and in the next. */
	private static float[][] shares(int count, int newCount) {
		float[][] shares = new float[count][2];
		for (int i = 0; i < count; i++) {
			double end = (i + 1) * (double) newCount / count;
			double next = i * newCount / count + 1;
			shares[i][1] = (float) Math.max(0, end - next);
			shares[i][0] = newCount / (float) count - shares[i][1];
		}
		return shares;
	}
}

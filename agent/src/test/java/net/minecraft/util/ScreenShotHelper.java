package net.minecraft.util;

import java.io.File;
import net.minecraft.client.PictureWriter;
import net.minecraft.client.RenderTarget;

/** Stand-in with the methods of 1.12.2. */
public class ScreenShotHelper {
	public static Object saveScreenshot(File folder, String name, int width, int height, RenderTarget target) {
		return PictureWriter.take(folder, name, target.name() + " " + width + "x" + height);
	}

	public static Object saveScreenshot(File folder, int width, int height, RenderTarget target) {
		throw new IllegalStateException("wrong overload");
	}
}

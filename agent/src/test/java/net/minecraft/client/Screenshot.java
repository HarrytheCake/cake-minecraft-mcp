package net.minecraft.client;

import java.io.File;
import java.util.function.Consumer;

/** Stand-in with the methods of 1.20.4 and 26.4.1. */
public class Screenshot {
	public static void grab(File folder, String name, RenderTarget target, Consumer<Object> callback) {
		callback.accept(PictureWriter.take(folder, name, target.name + " 4"));
	}

	public static void grab(File folder, String name, RenderTarget target, int scale, Consumer<Object> callback) {
		callback.accept(PictureWriter.take(folder, name, target.name + " 5 " + scale));
	}

	public static void grab(File folder, RenderTarget target, Consumer<Object> callback) {
		throw new IllegalStateException("wrong overload");
	}
}

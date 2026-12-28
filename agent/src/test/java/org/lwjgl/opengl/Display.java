package org.lwjgl.opengl;

import java.util.ArrayList;
import java.util.List;

public class Display {
	public static final List<String> CALLS = new ArrayList<>();
	public static boolean visible = true;
	private static final WindowsDisplay IMPLEMENTATION = new WindowsDisplay();

	public static void create() {
		IMPLEMENTATION.createWindow(null, null, null, 1, 2);
	}

	public static void activate() {
		IMPLEMENTATION.appActivate();
	}

	public static void setResizable(boolean resizable) {
		IMPLEMENTATION.setResizable(resizable);
	}

	public static boolean isActive() {
		return IMPLEMENTATION.isActive();
	}

	/** LWJGL 2 makes a new window for that. */
	public static void setFullscreen(boolean fullscreen) {
		IMPLEMENTATION.destroyWindow();
		create();
	}

	public static int getWidth() {
		return 854;
	}

	public static int getHeight() {
		return 480;
	}

	public static boolean isVisible() {
		return visible;
	}
}

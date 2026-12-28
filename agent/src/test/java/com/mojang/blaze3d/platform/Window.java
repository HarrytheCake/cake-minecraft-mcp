package com.mojang.blaze3d.platform;

/** Stand-in for a window of 854×480 with a GUI scale of 2. */
public class Window {
	public int getScreenWidth() {
		return 854;
	}

	public int getScreenHeight() {
		return 480;
	}

	public int getGuiScaledWidth() {
		return 427;
	}

	public int getGuiScaledHeight() {
		return 240;
	}
}

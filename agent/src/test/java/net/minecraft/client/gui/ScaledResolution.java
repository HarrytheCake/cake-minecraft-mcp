package net.minecraft.client.gui;

import oldgame.OldMinecraft;

public class ScaledResolution {
	public ScaledResolution(OldMinecraft client) {
		if (client == null) throw new NullPointerException();
	}

	public int getScaledWidth() {
		return 427;
	}

	public int getScaledHeight() {
		return 240;
	}
}

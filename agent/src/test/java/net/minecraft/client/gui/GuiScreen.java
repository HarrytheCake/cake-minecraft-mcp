package net.minecraft.client.gui;

import java.util.ArrayList;
import java.util.List;
import oldgame.OldMinecraft;

/** 1.12.2: has buttons, but no title and no other widgets. */
public class GuiScreen {
	public OldMinecraft mc;
	public List<GuiButton> buttonList = new ArrayList<>();

	protected void keyTyped(char typed, int key) {
		if (key == 1) mc.displayGuiScreen(null);
	}
}

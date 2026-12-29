package net.minecraft.client.gui.inventory;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.inventory.Container;

public class GuiContainer extends GuiScreen {
	public Container inventorySlots = new Container();
	protected int guiLeft = 125;
	protected int guiTop = 37;
}

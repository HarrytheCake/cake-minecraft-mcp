package net.minecraft.client.gui;

public class GuiMainMenu extends GuiScreen {
	public GuiMainMenu() {
		buttonList.add(new GuiButton(100, 100, "Options..."));
	}

	@Override
	protected void keyTyped(char typed, int key) {}
}

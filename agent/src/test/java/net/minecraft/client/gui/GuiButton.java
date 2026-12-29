package net.minecraft.client.gui;

/** 1.12.2 */
public class GuiButton {
	protected int width = 200;
	protected int height = 20;
	public int x;
	public int y;
	public String displayString;
	public boolean enabled = true;
	public boolean visible = true;

	public GuiButton(int x, int y, String text) {
		this.x = x;
		this.y = y;
		this.displayString = text;
	}
}

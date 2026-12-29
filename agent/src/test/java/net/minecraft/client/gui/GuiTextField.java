package net.minecraft.client.gui;

/** 1.12.2: no screen has a list of these, and it has no parent in common with a button. */
public class GuiTextField {
	public int x = 100;
	public int y = 60;
	public int width = 200;
	public int height = 20;
	private String text;
	private boolean isFocused;
	private boolean isEnabled = true;
	private boolean visible = true;

	public GuiTextField(String text, boolean focused) {
		this.text = text;
		this.isFocused = focused;
	}

	public String getText() {
		return text;
	}

	public boolean isFocused() {
		return isFocused;
	}
}

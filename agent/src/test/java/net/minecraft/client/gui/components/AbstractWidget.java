package net.minecraft.client.gui.components;

import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.network.chat.Component;

public abstract class AbstractWidget implements GuiEventListener {
	private int x;
	private int y;
	protected int width;
	protected int height;
	private final Component message;
	public boolean active = true;
	public boolean visible = true;

	protected AbstractWidget(int x, int y, int width, int height, Component message) {
		this.x = x;
		this.y = y;
		this.width = width;
		this.height = height;
		this.message = message;
	}

	public int getX() {
		return x;
	}

	public int getY() {
		return y;
	}

	public void setX(int x) {
		this.x = x;
	}

	public void setY(int y) {
		this.y = y;
	}

	public int getWidth() {
		return width;
	}

	public int getHeight() {
		return height;
	}

	public Component getMessage() {
		return message;
	}

	public boolean isMouseOver(double mouseX, double mouseY) {
		return active && visible && mouseX >= x && mouseY >= y && mouseX < x + width && mouseY < y + height;
	}
}

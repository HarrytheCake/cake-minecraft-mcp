package net.minecraft.client.gui;

public abstract class GuiSlot {
	public int top = 32;
	public int bottom = 132;
	public int right = 400;
	public int left = 0;
	public final int slotHeight = 25;
	protected float amountScrolled = 10.5f;
	protected int headerPadding;

	protected abstract int getSize();

	public int getAmountScrolled() {
		return (int) amountScrolled;
	}

	public int getListWidth() {
		return 220;
	}
}

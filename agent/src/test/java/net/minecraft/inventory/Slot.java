package net.minecraft.inventory;

import net.minecraft.item.ItemStack;

public class Slot {
	public int xPos;
	public int yPos;
	private final ItemStack stack;

	public Slot(int x, int y, ItemStack stack) {
		this.xPos = x;
		this.yPos = y;
		this.stack = stack;
	}

	public ItemStack getStack() {
		return stack;
	}

	public boolean isEnabled() {
		return true;
	}
}

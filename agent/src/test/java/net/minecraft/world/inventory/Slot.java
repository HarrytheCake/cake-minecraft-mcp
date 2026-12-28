package net.minecraft.world.inventory;

import net.minecraft.world.item.ItemStack;

public class Slot {
	public int index;
	public final int x;
	public final int y;
	private final ItemStack stack;

	public Slot(int x, int y, ItemStack stack) {
		this.x = x;
		this.y = y;
		this.stack = stack;
	}

	public ItemStack getItem() {
		return stack;
	}

	public boolean isActive() {
		return true;
	}
}

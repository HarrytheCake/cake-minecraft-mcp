package net.minecraft.world.item;

import net.minecraft.network.chat.Component;

public class ItemStack {
	private final Item item;
	private final int count;
	private final String name;

	public ItemStack(Item item, int count, String name) {
		this.item = item;
		this.count = count;
		this.name = name;
	}

	public boolean isEmpty() {
		return count == 0;
	}

	public Item getItem() {
		return item;
	}

	public int getCount() {
		return count;
	}

	public Component getHoverName() {
		return Component.literal(name);
	}
}

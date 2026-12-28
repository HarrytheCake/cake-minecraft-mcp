package net.minecraft.world.item;

import net.minecraft.core.Holder;

public class Item {
	private final String id;

	public Item(String id) {
		this.id = id;
	}

	public Holder.Reference<Item> builtInRegistryHolder() {
		return new Holder.Reference<>(id);
	}
}

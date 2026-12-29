package net.minecraft.core;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

/** Until 1.17 an item doesn't know its own name. */
public abstract class Registry<T> {
	public static final Registry<Item> ITEM = new Registry<Item>() {
		@Override
		public ResourceLocation getKey(Item item) {
			return item.builtInRegistryHolder().key().location();
		}
	};

	public abstract ResourceLocation getKey(T thing);
}

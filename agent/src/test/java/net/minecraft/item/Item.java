package net.minecraft.item;

public class Item {
	private final String id;

	Item(String id) {
		this.id = id;
	}

	/** From Forge. */
	public StringBuilder getRegistryName() {
		return new StringBuilder("minecraft:" + id);
	}
}

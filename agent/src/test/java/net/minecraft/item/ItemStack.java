package net.minecraft.item;

public class ItemStack {
	private final String id;
	private final int count;

	public ItemStack(String id, int count) {
		this.id = id;
		this.count = count;
	}

	public boolean isEmpty() {
		return count == 0;
	}

	public Item getItem() {
		return new Item(id);
	}

	public String getDisplayName() {
		return "A " + id;
	}

	public int getCount() {
		return count;
	}
}

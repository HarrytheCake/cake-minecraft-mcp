package net.minecraft.client;

public class KeyMapping {
	private final String name;
	private int clickCount;

	public KeyMapping(String name) {
		this.name = name;
	}

	public String getName() {
		return name;
	}

	public boolean consumeClick() {
		if (clickCount == 0) return false;
		clickCount--;
		return true;
	}
}

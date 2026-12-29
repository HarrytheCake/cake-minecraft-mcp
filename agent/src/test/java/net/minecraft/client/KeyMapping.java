package net.minecraft.client;

public class KeyMapping {
	private final String name;
	private boolean isDown;
	private int clickCount;

	public KeyMapping(String name) {
		this.name = name;
	}

	public String getName() {
		return name;
	}

	public boolean isDown() {
		return isDown;
	}

	/** With "toggle" in the settings of the game, a second press lets go. */
	public void setDown(boolean down) {
		throw new IllegalStateException("must work with toggle keys too");
	}

	public boolean consumeClick() {
		if (clickCount == 0) return false;
		clickCount--;
		return true;
	}

	/** What the game does with every key when a screen opens. */
	void release() {
		isDown = false;
		clickCount = 0;
	}
}

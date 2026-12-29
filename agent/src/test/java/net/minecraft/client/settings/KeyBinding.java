package net.minecraft.client.settings;

public class KeyBinding {
	private final String description;
	public boolean pressed;
	private int pressTime;

	public KeyBinding(String description) {
		this.description = description;
	}

	public String getKeyDescription() {
		return description;
	}

	public boolean isPressed() {
		if (pressTime == 0) return false;
		pressTime--;
		return true;
	}
}

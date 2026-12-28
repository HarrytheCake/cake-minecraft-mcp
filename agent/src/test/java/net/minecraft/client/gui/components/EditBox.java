package net.minecraft.client.gui.components;

import net.minecraft.network.chat.Component;

public class EditBox extends AbstractWidget {
	private final String value;

	public EditBox(int x, int y, String label, String value) {
		super(x, y, 100, 20, Component.literal(label));
		this.value = value;
	}

	public String getValue() {
		return value;
	}
}

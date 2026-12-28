package net.minecraft.client.gui.screens;

import net.minecraft.client.gui.components.Button;

/** Asks for example whether a world shall be deleted. */
public class ConfirmScreen extends Screen {
	public ConfirmScreen() {
		super("Are you sure?");
	}

	@Override
	protected void init() {
		add(new Button(100, 100, 98, 20, "Yes", () -> {}));
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return false;
	}
}

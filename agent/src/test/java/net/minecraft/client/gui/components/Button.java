package net.minecraft.client.gui.components;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class Button extends AbstractWidget {
	private final Runnable onPress;
	/** How often it was pressed, and the last button and modifier keys. */
	public int presses;
	public String last;

	public Button(int x, int y, int width, int height, String text, Runnable onPress) {
		super(x, y, width, height, text == null ? null : Component.literal(text));
		this.onPress = onPress;
	}

	public Button(int x, int y, String text) {
		this(x, y, 100, 20, text, () -> {});
	}

	@Override
	public boolean mouseClicked(double mouseX, double mouseY, int button) {
		if (!isMouseOver(mouseX, mouseY)) return false;
		presses++;
		last = button + (Screen.hasShiftDown() ? " shift" : "") + (Screen.hasControlDown() ? " ctrl" : "");
		onPress.run();
		return true;
	}
}

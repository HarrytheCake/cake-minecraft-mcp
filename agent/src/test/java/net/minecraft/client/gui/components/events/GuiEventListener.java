package net.minecraft.client.gui.components.events;

public interface GuiEventListener {
	default boolean mouseClicked(double x, double y, int button) {
		return false;
	}
}

package net.minecraft.client.gui.components.events;

import java.util.List;

public interface ContainerEventHandler extends GuiEventListener {
	List<? extends GuiEventListener> children();

	default GuiEventListener getFocused() {
		return null;
	}

	@Override
	default boolean mouseClicked(double x, double y, int button) {
		for (GuiEventListener child : children()) {
			if (child.mouseClicked(x, y, button)) return true;
		}
		return false;
	}
}

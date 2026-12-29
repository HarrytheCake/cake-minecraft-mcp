package net.minecraft.client.gui.components;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.network.chat.Component;

public abstract class AbstractSelectionList<E extends AbstractSelectionList.Entry<E>> extends AbstractWidget implements ContainerEventHandler {
	protected final int itemHeight;
	private final List<E> children = new ArrayList<>();
	public double scroll;
	/** Until 1.20.2, when a list was no widget. */
	public int x0;
	public int y0;
	public int x1;
	public int y1;

	protected AbstractSelectionList(int x, int y, int width, int height, int itemHeight) {
		super(x, y, width, height, Component.literal(""));
		this.itemHeight = itemHeight;
		x0 = x;
		y0 = y;
		x1 = x + width;
		y1 = y + height;
	}

	@Override
	public final List<E> children() {
		return children;
	}

	public int getRowWidth() {
		return 220;
	}

	public int getRowLeft() {
		return getX() + width / 2 - getRowWidth() / 2 + 2;
	}

	protected int getRowTop(int index) {
		return getY() + 4 - (int) scroll + index * itemHeight;
	}

	protected int getRowBottom(int index) {
		return getRowTop(index) + itemHeight;
	}

	@Override
	public boolean mouseClicked(double x, double y, int button) {
		if (!isMouseOver(x, y)) return false;
		for (int i = 0; i < children.size(); i++) {
			if (y >= getRowTop(i) && y < getRowBottom(i)) return children.get(i).mouseClicked(x, y, button);
		}
		return false;
	}

	public abstract static class Entry<E extends Entry<E>> implements GuiEventListener {}
}

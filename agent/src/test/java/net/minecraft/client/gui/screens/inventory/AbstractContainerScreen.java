package net.minecraft.client.gui.screens.inventory;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;

public abstract class AbstractContainerScreen<T extends AbstractContainerMenu> extends Screen {
	protected int leftPos;
	protected int topPos;
	protected final T menu;
	/** The slot that was clicked last, with button and modifier keys. */
	public String clicked;

	protected AbstractContainerScreen(T menu, String title) {
		super(title);
		this.menu = menu;
	}

	@Override
	protected void init() {
		leftPos = (width - 176) / 2;
		topPos = (height - 166) / 2;
	}

	@Override
	public boolean mouseClicked(double x, double y, int button) {
		if (super.mouseClicked(x, y, button)) return true;
		for (Slot slot : menu.slots) {
			double dx = x - leftPos - slot.x;
			double dy = y - topPos - slot.y;
			if (slot.isActive() && dx >= 0 && dy >= 0 && dx < 16 && dy < 16) {
				clicked = slot.index + " " + button + (hasShiftDown() ? " shift" : "") + (hasControlDown() ? " ctrl" : "");
				return true;
			}
		}
		return false;
	}
}

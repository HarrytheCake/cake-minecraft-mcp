package net.minecraft.client.gui;

/** 1.12.2: the row at the top is at {@code top + 4}, and every row is 4 pixels lower than its place. */
public abstract class GuiListExtended extends GuiSlot {
	public interface IGuiListEntry {}

	public abstract IGuiListEntry getListEntry(int index);
}

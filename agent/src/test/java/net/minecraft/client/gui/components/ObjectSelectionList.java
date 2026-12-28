package net.minecraft.client.gui.components;

import net.minecraft.network.chat.Component;

public abstract class ObjectSelectionList<E extends AbstractSelectionList.Entry<E>> extends AbstractSelectionList<E> {
	protected ObjectSelectionList(int x, int y, int width, int height, int itemHeight) {
		super(x, y, width, height, itemHeight);
	}

	public abstract static class Entry<E extends Entry<E>> extends AbstractSelectionList.Entry<E> {
		public abstract Component getNarration();
	}
}

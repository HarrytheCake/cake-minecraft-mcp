package net.minecraft.world.inventory;

import java.util.ArrayList;
import java.util.List;

public abstract class AbstractContainerMenu {
	public final List<Slot> slots = new ArrayList<>();

	protected void addSlot(Slot slot) {
		slot.index = slots.size();
		slots.add(slot);
	}
}

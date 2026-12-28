package net.minecraft.client.gui.screens.inventory;

import net.minecraft.client.gui.components.Button;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public class InventoryScreen extends AbstractContainerScreen<InventoryScreen.Menu> {
	public static class Menu extends AbstractContainerMenu {
		/** Mods name their own fields as they like. */
		private final String slots = "mine";

		public Menu() {
			addSlot(new Slot(8, 84, new ItemStack(new Item("minecraft:stone"), 64, "Stone")));
			addSlot(new Slot(26, 84, new ItemStack(null, 0, "Air")));
			addSlot(new Slot(-2000, -2000, new ItemStack(null, 0, "Air"))); // hidden, as the creative inventory does it
		}

		@Override
		public String toString() {
			return slots;
		}
	}

	public InventoryScreen(Object player) {
		super(new Menu(), "Crafting");
	}

	public AbstractContainerMenu menu() {
		return menu;
	}

	@Override
	protected void init() {
		super.init();
		add(new Button(leftPos + 104, topPos + 61, 20, 18, "", () -> {}));
	}
}

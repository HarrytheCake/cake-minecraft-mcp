package net.minecraft.client.gui.screens;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.network.chat.Component;

public abstract class Screen implements ContainerEventHandler {
	private final Component title;
	private final List<GuiEventListener> children = new ArrayList<>();
	private GuiEventListener focused;
	protected Minecraft minecraft;
	public int width;
	public int height;

	protected Screen(String title) {
		this.title = title == null ? null : Component.literal(title);
	}

	public Component getTitle() {
		return title;
	}

	@Override
	public List<? extends GuiEventListener> children() {
		return children;
	}

	@Override
	public GuiEventListener getFocused() {
		return focused;
	}

	public void setFocused(GuiEventListener child) {
		focused = child;
	}

	public <T extends GuiEventListener> T add(T child) {
		children.add(child);
		return child;
	}

	/** Makes new widgets each time, as the game does. */
	public final void init(Minecraft minecraft, int width, int height) {
		this.minecraft = minecraft;
		this.width = width;
		this.height = height;
		children.clear();
		init();
	}

	protected void init() {}

	public boolean shouldCloseOnEsc() {
		return true;
	}

	public void onClose() {
		minecraft.setScreen(null);
	}

	public static boolean hasShiftDown() {
		return Minecraft.isKeyDown(340) || Minecraft.isKeyDown(344);
	}

	public static boolean hasControlDown() {
		return Minecraft.isKeyDown(341) || Minecraft.isKeyDown(345);
	}
}

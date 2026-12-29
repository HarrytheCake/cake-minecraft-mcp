package net.minecraft.client.player;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.entity.Entity;

public class LocalPlayer extends Entity {
	public final ClientPacketListener connection = new ClientPacketListener();

	public LocalPlayer() {
		super("entity.minecraft.player", "Me");
	}
}

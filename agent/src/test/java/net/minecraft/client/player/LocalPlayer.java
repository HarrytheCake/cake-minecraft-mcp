package net.minecraft.client.player;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;

public class LocalPlayer extends Entity {
	public final ClientPacketListener connection = new ClientPacketListener();

	/** 1.19.2: with the picture of the message, which may be null. */
	private void commandSigned(String command, Component preview) {
		connection.commands.add("signed " + command + " with " + preview);
	}

	public LocalPlayer() {
		super("entity.minecraft.player", "Me");
	}
}

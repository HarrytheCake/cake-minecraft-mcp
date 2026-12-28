package net.minecraft.client.multiplayer;

import java.util.ArrayList;
import java.util.List;

public class ClientPacketListener {
	public final List<String> commands = new ArrayList<>();

	public void sendCommand(String command) {
		commands.add(command + " @" + Thread.currentThread().getName());
	}
}

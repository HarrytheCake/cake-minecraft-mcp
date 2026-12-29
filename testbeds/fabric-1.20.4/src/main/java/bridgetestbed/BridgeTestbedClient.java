package bridgetestbed;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;

/** A key that opens no screen, and has no button on the keyboard. */
public class BridgeTestbedClient implements ClientModInitializer {
	private static final KeyMapping WAVE = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.bridge_testbed.wave", InputConstants.UNKNOWN.getValue(), "key.categories.misc"));
	private static int waves;

	@Override
	public void onInitializeClient() {
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (WAVE.consumeClick()) client.player.displayClientMessage(Component.literal("You wave, " + ++waves), false);
		});
	}
}

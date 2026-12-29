package net.minecraft.client;

public class Options {
	public final KeyMapping keyInventory = new KeyMapping("key.inventory");
	/** The game never asks for its clicks. */
	public final KeyMapping keyJump = new KeyMapping("key.jump");
	public final KeyMapping keyUse = new KeyMapping("key.use");
	public final KeyMapping keyShift = new KeyMapping("key.sneak");
	public final KeyMapping[] keyMappings = {keyJump, keyInventory, new KeyMapping("key.chat"), new KeyMapping("key.command"), new KeyMapping(null),
			keyUse, keyShift, new KeyMapping("key.attack")};
}

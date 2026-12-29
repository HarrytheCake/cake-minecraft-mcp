package net.minecraft.resources;

public class ResourceKey<T> {
	private final String id;

	public ResourceKey(String id) {
		this.id = id;
	}

	public ResourceLocation location() {
		return new ResourceLocation(id);
	}

	/** 26.4.1 */
	public ResourceLocation identifier() {
		return location();
	}
}

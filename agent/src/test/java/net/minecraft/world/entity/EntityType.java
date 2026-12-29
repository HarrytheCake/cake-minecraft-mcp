package net.minecraft.world.entity;

public class EntityType {
	private final String id;

	public EntityType(String id) {
		this.id = id;
	}

	public String getDescriptionId() {
		return id;
	}
}

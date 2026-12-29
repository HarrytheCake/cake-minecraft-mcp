package net.minecraft.entity;

import java.util.UUID;

public class Entity {
	public double posX = 0.5;
	public double posY = 64;
	public double posZ = 0.5;
	public float rotationYaw = 90;
	public float rotationPitch;

	public float getEyeHeight() {
		return 1.62f;
	}

	protected final String getEntityString() {
		return "minecraft:cow";
	}

	public String getName() {
		return "Bessie";
	}

	public UUID getUniqueID() {
		return new UUID(1, 2);
	}
}

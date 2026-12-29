package net.minecraft.world.entity;

import java.util.UUID;
import net.minecraft.network.chat.Component;

public class Entity {
	private final EntityType type;
	private final String name;
	private float yaw = 90;
	private float pitch;

	public Entity(String type, String name) {
		this.type = new EntityType(type);
		this.name = name;
	}

	public UUID getUUID() {
		return new UUID(1, 2);
	}

	public EntityType getType() {
		return type;
	}

	public Component getName() {
		return Component.literal(name);
	}

	public final double getX() {
		return 0.5;
	}

	public double getEyeY() {
		return 65.62;
	}

	public final double getZ() {
		return 0.5;
	}

	public float getYRot() {
		return yaw;
	}

	public float getXRot() {
		return pitch;
	}

	public void setYRot(float yaw) {
		this.yaw = yaw;
	}

	public void setXRot(float pitch) {
		this.pitch = pitch;
	}
}

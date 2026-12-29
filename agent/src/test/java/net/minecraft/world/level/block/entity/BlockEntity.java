package net.minecraft.world.level.block.entity;

import net.minecraft.core.BlockPos;

public abstract class BlockEntity {
	public static int removed;
	protected BlockPos worldPosition;

	public void setRemoved() {
		removed++;
	}

	public void load() {}
}

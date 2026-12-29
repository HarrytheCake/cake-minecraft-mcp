package net.minecraft.util.math;

import net.minecraft.entity.Entity;

/** One class for a block, an entity and nothing. */
public class RayTraceResult {
	public enum Type { MISS, BLOCK, ENTITY }

	private final BlockPos blockPos;
	public Type typeOfHit;
	public String sideHit = "north";
	public Entity entityHit;

	public RayTraceResult(Type type, BlockPos pos, Entity entity) {
		typeOfHit = type;
		blockPos = pos;
		entityHit = entity;
	}

	public BlockPos getBlockPos() {
		return blockPos;
	}
}

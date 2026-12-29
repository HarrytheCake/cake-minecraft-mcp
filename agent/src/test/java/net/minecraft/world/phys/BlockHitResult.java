package net.minecraft.world.phys;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

public class BlockHitResult extends HitResult {
	private final BlockPos pos;
	private final Direction side;

	/** Without a side it's a miss, which has a position too. */
	public BlockHitResult(BlockPos pos, Direction side) {
		this.pos = pos;
		this.side = side;
	}

	public BlockPos getBlockPos() {
		return pos;
	}

	public Direction getDirection() {
		return side;
	}

	@Override
	public Type getType() {
		return side == null ? Type.MISS : Type.BLOCK;
	}
}

package net.minecraft.world.level;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.entity.BlockEntity;

public abstract class Level {
	private static final ResourceKey<Level> OVERWORLD = new ResourceKey<>(null);

	public volatile long time;
	/** The rest is air. */
	public final Map<BlockPos, String> blocks = new HashMap<>();

	public final Map<BlockPos, BlockEntity> blockEntities = new HashMap<>();

	public BlockEntity getBlockEntity(BlockPos pos) {
		return blockEntities.get(pos);
	}

	public ResourceKey<Level> dimension() {
		return OVERWORLD;
	}

	public long getGameTime() {
		return time;
	}

	public Object getBlockState(BlockPos pos) {
		return "Block{" + blocks.getOrDefault(pos, "minecraft:air") + "}";
	}
}

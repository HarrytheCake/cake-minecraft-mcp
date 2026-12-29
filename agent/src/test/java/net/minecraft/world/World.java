package net.minecraft.world;

import net.minecraft.util.math.BlockPos;

public class World {
	public static class WorldProvider {
		public DimensionType getDimensionType() {
			return DimensionType.OVERWORLD;
		}
	}

	public enum DimensionType {
		OVERWORLD;

		public int getId() {
			return 0;
		}
	}

	public final WorldProvider provider = new WorldProvider();
	public final Object machine;
	public volatile long time;

	public World(Object machine) {
		this.machine = machine;
	}

	public long getTotalWorldTime() {
		return time;
	}

	public String getBlockState(BlockPos pos) {
		return "minecraft:chest[facing=north]";
	}

	public Object getTileEntity(BlockPos pos) {
		return pos.getY() == 65 ? machine : null;
	}
}

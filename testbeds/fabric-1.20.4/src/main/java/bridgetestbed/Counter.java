package bridgetestbed;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Its count is only known to the server, like the data of most machines. */
class Counter extends BlockEntity {
	static final Counter NONE = null;
	static final Total TOTAL = new Total();

	private int count;

	Counter(BlockPos pos, BlockState state) {
		super(BridgeTestbed.COUNTER_ENTITY, pos, state);
	}

	int add(int more) {
		TOTAL.sum += more;
		return count += more;
	}

	/** An object that lives in a static field. */
	static class Total {
		private long sum;

		long sum() {
			return sum;
		}
	}

	static String where(Level level, Player player, BlockPos pos) {
		return Thread.currentThread().getName() + " " + level.getClass().getSimpleName() + " " + player.getClass().getSimpleName() + " " + level.getBlockState(pos);
	}

	static String kind(int n) {
		return "int";
	}

	static String kind(float n) {
		return "float";
	}

	static void fail() {
		throw new IllegalStateException("The counter is broken");
	}

	static void sleep(int seconds) throws InterruptedException {
		Thread.sleep(seconds * 1000L);
	}
}

package example.mod;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/** What a mod might have. */
public class Machine extends BlockEntity implements Named {
	public static final Machine INSTANCE = new Machine();
	public static final Machine NOTHING = null;
	private static String secret = "s3cret";
	private static final int COUNT = 7;

	private int energy = 40;
	public final double heat = 1.5;

	/** A static method runs without an object. */
	static String hello(String name) {
		return "Hello " + name + " @" + Thread.currentThread().getName();
	}

	private int add(int more) {
		energy += more;
		return energy;
	}

	/** Overrides the game's. */
	@Override
	public void load() {
		energy = 0;
	}

	static String all(boolean a, byte b, short c, int d, long e, float f, double g, char h, String i, CharSequence j, Colour k, BlockPos l, Object m) {
		return a + " " + b + " " + c + " " + d + " " + e + " " + f + " " + g + " " + h + " " + i + " " + j + " " + k + " " + l + " " + m;
	}

	static String boxes(Integer a, Long b, Boolean c, Double d) {
		return a + " " + b + " " + c + " " + d;
	}

	static String overloaded(int n) {
		return "int";
	}

	static String overloaded(long n) {
		return "long";
	}

	static String overloaded(String s) {
		return "text";
	}

	static String where(Level level, Entity player, Object server) {
		return System.identityHashCode(level) + " " + System.identityHashCode(player) + " " + server;
	}

	static String text(String s) {
		return s;
	}

	static void nothing() {}

	static List<Integer> many() {
		return IntStream.range(0, 60).boxed().collect(Collectors.toList());
	}

	static int[] array() {
		return new int[] {1, 2, 3};
	}

	static Map<String, Object> map() {
		return Collections.singletonMap("a", Arrays.asList(1, 2));
	}

	/** As if another thread changed it meanwhile. */
	static List<Integer> changing() {
		return new java.util.AbstractList<Integer>() {
			@Override
			public Integer get(int index) {
				throw new java.util.ConcurrentModificationException();
			}

			@Override
			public int size() {
				return 3;
			}
		};
	}

	static String longText() {
		return String.join("", Collections.nCopies(3000, "x"));
	}

	static double notANumber() {
		return Double.NaN;
	}

	static Object unprintable() {
		return new Object() {
			@Override
			public String toString() {
				throw new IllegalStateException("no text");
			}
		};
	}

	static void fail(int depth) {
		if (depth > 0) fail(depth - 1);
		throw new IllegalArgumentException("not like this");
	}

	static void recurse() {
		recurse();
	}

	static void sleep(int ms) throws InterruptedException {
		Thread.sleep(ms);
	}

	static Runnable lambda() {
		return () -> secret = "changed";
	}

	@Override
	public String toString() {
		return "Machine with " + energy;
	}

	public static class Part {
		static int size() {
			return COUNT;
		}
	}
}

package org.lwjgl.input;

import java.util.ArrayDeque;
import java.util.Queue;

/** Stand-in for LWJGL 2.9.4: poll fetches from the system what the other methods report. */
public class Keyboard {
	/** Keys of the real keyboard. */
	public static final Queue<Integer> REAL = new ArrayDeque<>();
	private static final Queue<Integer> READ = new ArrayDeque<>();
	private static boolean down;

	public static void poll() {
		down = !REAL.isEmpty();
		READ.addAll(REAL);
		REAL.clear();
	}

	public static boolean next() {
		return READ.poll() != null;
	}

	public static boolean isKeyDown(int key) {
		return down;
	}
}

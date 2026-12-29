package org.lwjgl.input;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

/** Stand-in with the members of LWJGL 2.9.4: poll fetches from the system what the other methods report. */
public class Mouse {
	public static final List<String> CALLS = new ArrayList<>();
	/** Events of the real mouse: button, x, y. */
	public static final Queue<int[]> REAL = new ArrayDeque<>();
	private static final Queue<int[]> READ = new ArrayDeque<>();

	private static int x;
	private static int y;
	private static int dwheel;
	private static boolean down;
	private static int eventButton;
	private static boolean eventState;
	private static int event_dx;
	private static int event_dy;
	private static int event_dwheel;
	private static int event_x;
	private static int event_y;
	private static long event_nanos;

	public static void poll() {
		for (int[] e; (e = REAL.poll()) != null; ) {
			READ.add(e);
			x = e[1];
			y = e[2];
			dwheel += 120;
			down = true;
		}
	}

	public static String polled() {
		return down + " " + x + " " + y + " " + dwheel;
	}

	public static int getX() {
		return x;
	}

	public static int getY() {
		return y;
	}

	public static boolean next() {
		int[] e = READ.poll();
		if (e == null) return false;
		eventButton = e[0];
		event_x = e[1];
		event_y = e[2];
		event_dwheel = 120;
		return true;
	}

	public static void setGrabbed(boolean grab) {
		CALLS.add("grab " + grab);
	}

	public static void setCursorPosition(int newX, int newY) {
		CALLS.add("warp " + newX + " " + newY);
	}

	public static String event() {
		return eventButton + " " + eventState + " " + event_x + " " + event_y + " " + event_dx + " " + event_dy + " " + event_dwheel
				+ " " + (event_nanos > 0) + " " + x + " " + y;
	}
}

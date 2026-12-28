package org.lwjgl.opengl;

import java.awt.Canvas;

/** Stand-in with the members of LWJGL 2.9.4. The three at the end are native there. */
final class WindowsDisplay {
	private boolean isFocused;

	public void createWindow(DrawableLWJGL drawable, DisplayMode mode, Canvas parent, int x, int y) {
		Display.CALLS.add("create " + x + " " + y);
		showWindow(5L, 10);
		if (parent == null) {
			setForegroundWindow(5L);
		}
		grabFocus();
	}

	public void destroyWindow() {
		Display.CALLS.add("destroy");
		isFocused = false;
	}

	public boolean isActive() {
		return isFocused;
	}

	/** The author clicked the window. */
	void appActivate() {
		isFocused = true;
		setForegroundWindow(5L);
		grabFocus();
	}

	private void grabFocus() {
		Display.CALLS.add("focus");
	}

	private static void showWindow(long window, int how) {
		Display.CALLS.add("show " + window + " " + how);
	}

	private static void setForegroundWindow(long window) {
		Display.CALLS.add("foreground " + window);
	}
}

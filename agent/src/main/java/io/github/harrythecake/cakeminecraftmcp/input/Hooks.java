package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.Log;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * What the changed input libraries call. They may not see the agent's classes, so they fetch this through the system
 * class loader, which always holds the agent, and only use types of Java itself: an Object[] with the method's name and
 * arguments goes in. The system properties would be simpler, but code that stores them all fails on a value that isn't text.
 */
public final class Hooks implements Function<Object[], Object> {
	/** Null: the libraries behave as if they weren't changed. */
	public static volatile Function<Object[], Object> installed;

	private static final int GLFW_FOCUSED = 0x20001;
	private static final int GLFW_FOCUS_ON_SHOW = 0x2000C;
	private static final int GLFW_CURSOR = 0x33001;
	private static final int GLFW_CURSOR_NORMAL = 0x34001;
	private static final int GLFW_CURSOR_DISABLED = 0x34003;
	private static final int SW_SHOWNOACTIVATE = 4;
	private static final int SDL_KEYS = 512; // SDL_SCANCODE_COUNT
	private static final ByteBuffer NO_KEYS = ByteBuffer.allocateDirect(SDL_KEYS);
	/** Long enough for a new frame at 10 FPS. */
	private static final long NEW_FRAME_MS = 100;

	/** The last callback the game gave GLFW, by method name: {method name, window, callback}. */
	final Map<String, Object[]> callbacks = new ConcurrentHashMap<>();
	/** The input libraries the game has loaded: class → its loader. */
	private final Map<String, ClassLoader> loaded = new ConcurrentHashMap<>();
	/** Clicks and wheel for LWJGL 2: {button, pressed, x, y, turn}, y from the bottom. Also the lock for what follows. */
	private final Queue<int[]> events = new ArrayDeque<>();
	/** Keys and text for LWJGL 2: {key, character, pressed}. */
	private final Queue<Object[]> keys = new ArrayDeque<>();
	/** The one the game reads now, or null if it's from the real keyboard. */
	private Object[] key;
	/** The wheel doesn't turn earlier. */
	private long notBefore;
	/** The game has read a part of the last input. */
	private boolean half;
	/** LWJGL 2: the window that is about to be replaced was the active one. */
	private boolean wasActive;
	/** While the real input is ignored: method and window → address of the callback GLFW doesn't get. */
	private final Map<String, Long> withheld = new ConcurrentHashMap<>();
	/** Methods whose failure is in the log. */
	private final Set<String> failed = ConcurrentHashMap.newKeySet();
	/** Where the bridge clicked or scrolled last, in window units. */
	private double pointerX;
	private double pointerY;
	/** GLFW's bits of the modifier keys the bridge holds down now. Main thread only. */
	private int held;

	final boolean quietStart;
	final boolean ignoreInput;

	/** The options of the session, see there. */
	public Hooks(boolean quietStart, boolean ignoreInput) {
		this.quietStart = quietStart;
		this.ignoreInput = ignoreInput;
	}

	public void install() {
		installed = this;
	}

	void loaded(String type, ClassLoader loader) {
		if (loader != null) loaded.put(type, loader);
	}

	/** Null if the game hasn't loaded this class. */
	ClassLoader loader(String type) {
		return loaded.get(type);
	}

	/** What the game gets if it asks for the position while the real mouse is ignored. */
	void pointAt(double x, double y) {
		pointerX = x;
		pointerY = y;
	}

	/** The game sees these keys as pressed until the next call, whatever the real ones do. */
	void hold(int modifiers) {
		held = modifiers;
	}

	/** Left and right. */
	private boolean holds(int key, int shift, int rightShift, int ctrl, int rightCtrl) {
		return (held & Clicker.SHIFT) != 0 && (key == shift || key == rightShift) || (held & Clicker.CTRL) != 0 && (key == ctrl || key == rightCtrl);
	}

	void addClick(int button, int x, int y) {
		synchronized (events) {
			begin();
			events.add(new int[] {button, 1, x, y, 0});
			events.add(new int[] {button, 0, x, y, 0});
		}
	}

	/** Lists turn where the pointer was in the last frame. So the pointer moves now, and the wheel turns a little later. */
	void addWheel(int x, int y, int turn, int times) {
		synchronized (events) {
			begin();
			notBefore = System.nanoTime() + NEW_FRAME_MS * 1_000_000;
			for (int i = 0; i < times; i++) events.add(new int[] {-1, 0, x, y, turn});
		}
	}

	void addKey(int key, char character, boolean down) {
		synchronized (events) {
			begin();
			keys.add(new Object[] {key, character, down});
		}
	}

	private void begin() {
		if (!hasEvents()) half = false;
	}

	boolean hasEvents() {
		synchronized (events) {
			return !events.isEmpty() || !keys.isEmpty();
		}
	}

	/** False if the game has read a part: then it must get the rest too, such as the release of a button. */
	boolean cancelEvents() {
		synchronized (events) {
			if (half || !hasEvents()) return false;
			events.clear();
			keys.clear();
			return true;
		}
	}

	private int[] nextClick() {
		synchronized (events) {
			int[] next = events.peek();
			if (next == null || next[4] != 0 && System.nanoTime() - notBefore < 0) return null;
			half = true;
			return events.poll();
		}
	}

	/** Null: the library's own next event. */
	private Object nextKey() {
		synchronized (events) {
			key = keys.poll();
			if (key == null) return null;
			half = true;
			return Boolean.TRUE;
		}
	}

	/** Where the pointer is while the game hasn't read all of the bridge's input. */
	private Integer pointer(int index) {
		synchronized (events) {
			int[] next = events.peek();
			return next == null ? null : next[index];
		}
	}

	/** SDL's bits for the left keys. */
	static short sdlModifiers(int held) {
		return (short) (((held & Clicker.SHIFT) != 0 ? 1 : 0) | ((held & Clicker.CTRL) != 0 ? 64 : 0));
	}

	/** SDL's keyboard with nothing but the held keys. */
	private ByteBuffer sdlKeys() {
		if (held == 0) return NO_KEYS.duplicate(); // the game may move the position
		ByteBuffer keys = ByteBuffer.allocateDirect(SDL_KEYS);
		if ((held & Clicker.CTRL) != 0) keys.put(224, (byte) 1).put(228, (byte) 1);
		if ((held & Clicker.SHIFT) != 0) keys.put(225, (byte) 1).put(229, (byte) 1);
		return keys;
	}

	@Override
	public Object apply(Object[] call) {
		try {
			switch ((String) call[0]) {
				case "getCurrentTimeMillis": // trial
					return Tempo.server();
				case "getSystemTime": // trial
					return Tempo.client();
				case "runTick": // trial
					Tempo.clientTicked();
					return null;
				case "tick": // trial
					Tempo.ticked();
					return null;
				case "getMouseOver": // trial
					MapScreen.sees((Float) call[1]);
					return FastBuilder.looks((Float) call[1]) ? Boolean.TRUE : null;
				case "glfwSetCursorPosCallback":
				case "glfwSetMouseButtonCallback":
				case "glfwSetScrollCallback":
				case "glfwSetKeyCallback":
				case "glfwSetCharCallback":
				case "glfwSetCharModsCallback":
					callbacks.put((String) call[0], call);
					return null;
				case "glfwDestroyWindow":
					callbacks.values().removeIf(c -> c[1].equals(call[1]));
					withheld.keySet().removeIf(key -> key.endsWith(" " + call[1]));
					return null;
				// quiet start
				case "nglfwCreateWindow":
					call(InputTransformer.GLFW, "org.lwjgl.glfw.GLFW", "glfwWindowHint", GLFW_FOCUSED, 0);
					if (knowsFocusOnShow()) call(InputTransformer.GLFW, "org.lwjgl.glfw.GLFW", "glfwWindowHint", GLFW_FOCUS_ON_SHOW, 0);
					return null;
				case "nSDL_CreateWindow":
				case "SDL_CreateWindowWithProperties":
					call(InputTransformer.SDL_VIDEO, "org.lwjgl.sdl.SDLHints", "SDL_SetHint", "SDL_WINDOW_ACTIVATE_WHEN_SHOWN", "0");
					return null;
				case "destroyWindow": // LWJGL 2 makes a new window for full screen
					wasActive = (Boolean) call(InputTransformer.WINDOWS_DISPLAY, "org.lwjgl.opengl.Display", "isActive");
					return null;
				case "showWindow":
					return wasActive ? call[2] : SW_SHOWNOACTIVATE;
				case "setForegroundWindow":
				case "grabFocus":
					return wasActive ? null : Boolean.TRUE;
				case "glfwGetKey":
					if (holds((Integer) call[2], 340, 344, 341, 345)) return 1;
					return ignoreInput ? Integer.valueOf(0) : null;
				// ignore the real input
				case "nglfwSetCursorPosCallback":
				case "nglfwSetMouseButtonCallback":
				case "nglfwSetScrollCallback":
				case "nglfwSetKeyCallback":
				case "nglfwSetCharCallback":
				case "nglfwSetCharModsCallback":
				case "nglfwSetPreeditCallback":
				case "nglfwSetPreeditCandidateCallback":
					Long previous = withheld.put(call[0] + " " + call[1], (Long) call[2]);
					return previous == null ? Long.valueOf(0) : previous;
				case "glfwGetMouseButton":
					return 0;
				case "glfwGetCursorPos":
					put(call[2], pointerX);
					put(call[3], pointerY);
					return Boolean.TRUE;
				case "SDL_PollEvent":
					return pollSdl(call[1]);
				case "SDL_GetMouseState":
					put(call[1], pointerX);
					put(call[2], pointerY);
					return 0;
				case "SDL_GetRelativeMouseState":
				case "SDL_GetGlobalMouseState":
					put(call[1], 0);
					put(call[2], 0);
					return 0;
				case "SDL_GetKeyboardState":
					return held != 0 || ignoreInput ? sdlKeys() : null;
				case "SDL_GetModState":
					return held != 0 || ignoreInput ? sdlModifiers(held) : null;
				case "poll": // LWJGL 2, mouse and keyboard
					return Boolean.TRUE;
				// always
				case "glfwSetInputMode":
					boolean captures = (Integer) call[2] == GLFW_CURSOR && (Integer) call[3] == GLFW_CURSOR_DISABLED;
					return captures ? GLFW_CURSOR_NORMAL : call[3];
				// LWJGL 2
				case "Mouse.next":
					return nextClick();
				case "getX":
					return pointer(2);
				case "getY":
					return pointer(3);
				case "Keyboard.next":
					return nextKey();
				case "getEventKey":
					return key == null ? null : key[0];
				case "getEventCharacter":
					return key == null ? null : key[1];
				case "getEventKeyState":
					return key == null ? null : key[2];
				case "isRepeatEvent":
					return key == null ? null : Boolean.FALSE;
				case "isKeyDown":
					return holds((Integer) call[1], 42, 54, 29, 157) ? Boolean.TRUE : null;
				default:
					return null;
			}
		} catch (RuntimeException | LinkageError e) { // never break the game's input
			if (failed.add((String) call[0])) Log.line("input: " + call[0] + ": " + e); // once: some run many times a second
			return call[0].equals("glfwSetInputMode") || call[0].equals("showWindow") ? call[call.length - 1] : null;
		}
	}

	/** Asks SDL until there is no event left or one the game may see. */
	private static Object pollSdl(Object event) {
		if (event == null) return null; // only asks whether there is an event
		ClassLoader game = event.getClass().getClassLoader();
		Object address = Clicker.call(game, SdlClicker.EVENT, event, "address");
		while ((Boolean) Clicker.call(game, "org.lwjgl.sdl.SDLEvents", null, "nSDL_PollEvent", address)) {
			if (!SdlClicker.isRealInput(game, event)) return true;
		}
		return false;
	}

	/** Writes the value where the C function would. Null: the caller doesn't want it. */
	private static void put(Object target, double value) {
		if (target instanceof double[]) ((double[]) target)[0] = value;
		if (target instanceof DoubleBuffer) ((DoubleBuffer) target).put(((DoubleBuffer) target).position(), value);
		if (target instanceof FloatBuffer) ((FloatBuffer) target).put(((FloatBuffer) target).position(), (float) value);
	}

	/** A static method of the library that was loaded together with this class. */
	private Object call(String loadedWith, String type, String method, Object... args) {
		return Clicker.call(loader(loadedWith), type, null, method, args);
	}

	/** LWJGL 3.1.6, for Minecraft 1.13, doesn't, and its GLFW answers with an error the game would see. */
	private boolean knowsFocusOnShow() {
		try {
			Class.forName("org.lwjgl.glfw.GLFW", true, loader(InputTransformer.GLFW)).getField("GLFW_FOCUS_ON_SHOW");
			return true;
		} catch (ReflectiveOperationException e) {
			return false;
		}
	}
}

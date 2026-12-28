package io.github.harrythecake.cakeminecraftmcp.input;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.game.Names;
import java.lang.reflect.InvocationTargetException;
import java.nio.IntBuffer;

/** Clicks in the game's own window through its input library, without touching the real mouse. Main thread only. */
public abstract class Clicker {
	/** Newest library first: a version that brings two uses the newer one. */
	public static Clicker find(ClassLoader game, Hooks hooks) {
		if (has(game, "org.lwjgl.sdl.SDLEvents")) return new SdlClicker(game);
		if (has(game, "org.lwjgl.glfw.GLFW")) return new GlfwClicker(game, hooks);
		if (has(game, "org.lwjgl.input.Mouse")) return new Lwjgl2Clicker(game, hooks);
		throw new BridgeError(Names.MISSING, "This game uses no input library the bridge knows (SDL, GLFW or LWJGL 2).");
	}

	private static boolean has(ClassLoader loader, String name) {
		try {
			Class.forName(name, false, loader);
			return true;
		} catch (ClassNotFoundException | LinkageError e) {
			return false;
		}
	}

	/** Width and height in window pixels; 0 and 0 if minimised. */
	public abstract int[] windowSize();

	/** Presses and releases a button: 0 left, 1 right, 2 middle. The position counts from the top left. */
	public abstract void click(double x, double y, int button);

	/** True while the game hasn't read the last click yet. */
	public boolean pending() {
		return false;
	}

	/** Withdraws a click the game hasn't read. False if it may still happen. Any thread. */
	public boolean cancel() {
		return false;
	}

	/** Calls a public method whose parameter types are exactly those of the arguments. A null target means static. */
	static Object call(ClassLoader loader, String type, Object target, String method, Object... args) {
		try {
			Class<?>[] types = new Class<?>[args.length];
			for (int i = 0; i < args.length; i++) types[i] = parameterType(args[i]);
			return Names.open(Class.forName(type, true, loader).getMethod(method, types)).invoke(target, args);
		} catch (InvocationTargetException e) {
			throw Names.unchecked(e.getCause());
		} catch (ReflectiveOperationException e) {
			throw new BridgeError(Names.MISSING, "The game's input library has no " + type + "." + method + ".");
		}
	}

	private static Class<?> parameterType(Object arg) {
		if (arg instanceof IntBuffer) return IntBuffer.class;
		if (arg instanceof Long) return long.class;
		if (arg instanceof Integer) return int.class;
		if (arg instanceof Byte) return byte.class;
		if (arg instanceof Float) return float.class;
		if (arg instanceof Double) return double.class;
		if (arg instanceof Boolean) return boolean.class;
		return arg.getClass();
	}
}

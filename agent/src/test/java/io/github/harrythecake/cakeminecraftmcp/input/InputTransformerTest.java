package io.github.harrythecake.cakeminecraftmcp.input;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InputTransformerTest {
	/** Loads one stand-in library through the transformer. Its classes can't see the agent's, as in the real game. */
	final class Library extends ClassLoader {
		private final String[] prefixes;

		Library(String... prefixes) {
			super(null);
			this.prefixes = prefixes;
		}

		@Override
		protected Class<?> findClass(String name) throws ClassNotFoundException {
			if (Arrays.stream(prefixes).noneMatch(name::startsWith)) throw new ClassNotFoundException(name);
			String path = name.replace('.', '/');
			try (InputStream in = InputTransformerTest.class.getResourceAsStream("/" + path + ".class")) {
				if (in == null) throw new ClassNotFoundException(name);
				ByteArrayOutputStream bytes = new ByteArrayOutputStream();
				for (int b; (b = in.read()) >= 0; ) bytes.write(b);
				byte[] original = bytes.toByteArray();
				byte[] changed = new InputTransformer(hooks).transform(this, path, null, null, original);
				byte[] used = changed == null ? original : changed;
				return defineClass(name, used, 0, used.length);
			} catch (java.io.IOException e) {
				throw new ClassNotFoundException(name, e);
			}
		}

		Object call(String type, String name, Object... args) throws Exception {
			for (Method m : loadClass(type).getMethods()) {
				if (m.getName().equals(name) && m.getParameterCount() == args.length) return m.invoke(null, args);
			}
			throw new NoSuchMethodException(name);
		}

		Object get(String type, String field) throws Exception {
			return loadClass(type).getField(field).get(null);
		}
	}

	static final String GLFW = "org.lwjgl.glfw.GLFW";
	static final String MOUSE = "org.lwjgl.input.Mouse";
	static final String SDL = "org.lwjgl.sdl.";

	final Hooks hooks = new Hooks();
	final Library glfw = new Library("org.lwjgl.glfw.");
	final Library lwjgl2 = new Library("org.lwjgl.input.", "org.lwjgl.opengl.");
	final Library sdl = new Library("org.lwjgl.sdl.", "org.lwjgl.PointerBuffer");

	@BeforeEach
	void install() {
		hooks.install();
	}

	@AfterEach
	void remove() {
		Hooks.installed = null;
	}

	Object callback(String type, List<String> seen) throws Exception {
		return Proxy.newProxyInstance(glfw, new Class<?>[] {glfw.loadClass("org.lwjgl.glfw." + type)}, (p, m, args) -> {
			if (m.getName().equals("invoke")) seen.add(Arrays.toString(args));
			return null;
		});
	}

	/** The clicker once the game has loaded this library. */
	Clicker clicker(Library library) throws Exception {
		library.loadClass(library == glfw ? GLFW : library == lwjgl2 ? MOUSE : SDL + "SDLEvents");
		return Clicker.of(hooks);
	}

	@Test
	void theLibraryTheGameLoadedIsUsed() throws Exception {
		// all three are in the class path
		Library all = new Library("org.lwjgl.");
		Clicker clicker = Clicker.of(hooks);
		assertEquals("NO_WINDOW", assertThrows(BridgeError.class, clicker::windowSize).code());
		all.loadClass(MOUSE);
		assertEquals(Lwjgl2Clicker.class, Clicker.find(hooks).getClass());
		all.loadClass(GLFW);
		assertEquals(GlfwClicker.class, Clicker.find(hooks).getClass());
		all.loadClass(SDL + "SDLEvents");
		assertEquals(SdlClicker.class, Clicker.find(hooks).getClass());

		// a mod's controller support loaded SDL, but the game's window is GLFW's
		Object callback = Proxy.newProxyInstance(all, new Class<?>[] {all.loadClass("org.lwjgl.glfw.GLFWCursorPosCallbackI")}, (p, m, args) -> null);
		all.call(GLFW, "glfwSetCursorPosCallback", 7L, callback);
		assertEquals(GlfwClicker.class, Clicker.find(hooks).getClass());
		assertArrayEquals(new int[] {854, 480}, clicker.windowSize());
	}

	@Test
	void glfwClickGoesThroughTheGamesCallbacks() throws Exception {
		List<String> seen = new ArrayList<>();
		glfw.call(GLFW, "glfwSetCursorPosCallback", 3L, callback("GLFWCursorPosCallbackI", new ArrayList<>())); // replaced below
		glfw.call(GLFW, "glfwSetCursorPosCallback", 7L, callback("GLFWCursorPosCallbackI", seen));
		glfw.call(GLFW, "glfwSetMouseButtonCallback", 7L, callback("GLFWMouseButtonCallbackI", seen));
		assertEquals("[cursor callback 3, cursor callback 7, button callback 7]", glfw.get(GLFW, "CALLS").toString());

		Clicker clicker = clicker(glfw);
		assertArrayEquals(new int[] {854, 480}, clicker.windowSize());
		clicker.click(10.5, 20, 1);
		assertEquals(Arrays.asList("[7, 10.5, 20.0]", "[7, 1, 1, 0]", "[7, 1, 0, 0]"), seen);
		assertFalse(clicker.pending());
	}

	@Test
	void glfwKeepsTheMouseFree() throws Exception {
		glfw.call(GLFW, "glfwSetInputMode", 7L, 0x33001, 0x34003);
		glfw.call(GLFW, "glfwSetInputMode", 7L, 0x33001, 0x34002);
		glfw.call(GLFW, "glfwSetInputMode", 7L, 0x33005, 0x34003);
		glfw.call(GLFW, "glfwSetCursorPos", 7L, 1.0, 2.0);
		assertEquals("[mode 33001 34001, mode 33001 34002, mode 33005 34003]", glfw.get(GLFW, "CALLS").toString());
	}

	@Test
	@SuppressWarnings("unchecked")
	void lwjgl2ReadsTheClickBeforeTheRealMouse() throws Exception {
		((Queue<int[]>) lwjgl2.get(MOUSE, "REAL")).add(new int[] {-1, 5, 6});
		Clicker clicker = clicker(lwjgl2);
		assertArrayEquals(new int[] {854, 480}, clicker.windowSize());
		clicker.click(10, 20, 0);

		// Y counts from the bottom; no movement or wheel; the position is the mouse position too
		assertTrue(clicker.pending());
		assertEquals(true, lwjgl2.call(MOUSE, "next"));
		assertEquals("0 true 10 459 0 0 0 true 10 459", lwjgl2.call(MOUSE, "event"));
		assertTrue(clicker.pending());
		assertEquals(true, lwjgl2.call(MOUSE, "next"));
		assertEquals("0 false 10 459 0 0 0 true 10 459", lwjgl2.call(MOUSE, "event"));
		assertFalse(clicker.pending());
		assertEquals(true, lwjgl2.call(MOUSE, "next"));
		assertTrue(lwjgl2.call(MOUSE, "event").toString().startsWith("-1 false 5 6 0 0 120"));
		assertEquals(false, lwjgl2.call(MOUSE, "next"));
	}

	@Test
	void aWithdrawnLwjgl2ClickNeverHappens() throws Exception {
		Clicker clicker = clicker(lwjgl2);
		clicker.click(10, 20, 0);
		assertTrue(clicker.cancel());
		assertEquals(false, lwjgl2.call(MOUSE, "next"));
	}

	@Test
	void aHalfReadLwjgl2ClickIsStillReleased() throws Exception {
		Clicker clicker = clicker(lwjgl2);
		clicker.click(10, 20, 0);
		assertEquals(true, lwjgl2.call(MOUSE, "next"));
		assertFalse(clicker.cancel());
		assertEquals(true, lwjgl2.call(MOUSE, "next"));
		assertTrue(lwjgl2.call(MOUSE, "event").toString().startsWith("0 false 10 459"));
	}

	@Test
	void lwjgl2KeepsTheMouseFree() throws Exception {
		lwjgl2.call(MOUSE, "setGrabbed", true);
		lwjgl2.call(MOUSE, "setGrabbed", false);
		lwjgl2.call(MOUSE, "setCursorPosition", 1, 2);
		assertEquals("[grab false, grab false]", lwjgl2.get(MOUSE, "CALLS").toString());
	}

	@Test
	void sdlClickIsPushedToTheGamesQueue() throws Exception {
		Clicker clicker = clicker(sdl);
		assertArrayEquals(new int[] {854, 480}, clicker.windowSize());
		clicker.click(10.5, 20, 1); // right is 3 in SDL
		assertEquals("[move window 1090 x 10.5 y 20.0, 1025 window 1090 button 3 down true clicks 1 x 10.5 y 20.0, "
				+ "1026 window 1090 button 3 down false clicks 1 x 10.5 y 20.0]", sdl.get(SDL + "SDLEvents", "CALLS").toString());
		assertEquals(0, sdl.get(SDL + "SDL_Event", "open"));
		assertTrue(clicker.pending());
		((Queue<?>) sdl.get(SDL + "SDLEvents", "QUEUE")).clear();
		assertFalse(clicker.pending());
	}

	@Test
	void aRefusedSdlClickIsAnErrorAndLeavesNothingBehind() throws Exception {
		for (int type : new int[] {1024, 1025, 1026}) {
			Clicker clicker = clicker(sdl);
			sdl.loadClass(SDL + "SDLEvents").getField("refused").setInt(null, type);
			BridgeError e = assertThrows(BridgeError.class, () -> clicker.click(10, 20, 0));
			assertEquals("CLICK_REFUSED", e.code());
			assertFalse(clicker.pending(), "a button stays pressed"); // refused at the release: the press is taken back
			assertEquals(0, sdl.get(SDL + "SDL_Event", "open"));
		}
	}

	@Test
	void sdlKeepsTheMouseFree() throws Exception {
		assertEquals(true, sdl.call(SDL + "SDLMouse", "SDL_SetWindowRelativeMouseMode", 90L, true));
		sdl.call(SDL + "SDLMouse", "SDL_WarpMouseInWindow", 90L, 1f, 2f);
		assertEquals("[relative false]", sdl.get(SDL + "SDLMouse", "CALLS").toString());
	}

	@Test
	void aMinimisedWindowHasNoSize() throws Exception {
		sdl.loadClass(SDL + "SDLVideo").getField("flags").setLong(null, 0x40);
		assertArrayEquals(new int[] {0, 0}, clicker(sdl).windowSize());
		lwjgl2.loadClass("org.lwjgl.opengl.Display").getField("visible").setBoolean(null, false);
		assertArrayEquals(new int[] {0, 0}, clicker(lwjgl2).windowSize());
	}

	@Test
	void withoutTheHookTheLibrariesBehaveAsBefore() throws Exception {
		remove();
		glfw.call(GLFW, "glfwSetInputMode", 7L, 0x33001, 0x34003);
		glfw.call(GLFW, "glfwSetCursorPos", 7L, 1.0, 2.0);
		glfw.call(GLFW, "glfwSetCursorPosCallback", 7L, null);
		assertEquals("[mode 33001 34003, warp 1.0 2.0, cursor callback 7]", glfw.get(GLFW, "CALLS").toString());
		lwjgl2.call(MOUSE, "setGrabbed", true);
		lwjgl2.call(MOUSE, "setCursorPosition", 1, 2);
		assertEquals("[grab true, warp 1 2]", lwjgl2.get(MOUSE, "CALLS").toString());
		assertEquals(false, lwjgl2.call(MOUSE, "next"));
		sdl.call(SDL + "SDLMouse", "SDL_SetWindowRelativeMouseMode", 90L, true);
		sdl.call(SDL + "SDLMouse", "SDL_WarpMouseInWindow", 90L, 1f, 2f);
		assertEquals("[relative true, warp 1.0 2.0]", sdl.get(SDL + "SDLMouse", "CALLS").toString());
	}

	@Test
	void anErrorLeavesTheClassAloneAndSaysSoOnce() {
		PrintStream err = System.err;
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		System.setErr(new PrintStream(out, true));
		try {
			assertNull(new InputTransformer(hooks).transform(null, "org/lwjgl/glfw/GLFW", null, null, new byte[] {1, 2, 3}));
			assertNull(new InputTransformer(hooks).transform(null, "some/other/Type", null, null, new byte[] {1, 2, 3}));
		} finally {
			System.setErr(err);
		}
		String[] lines = out.toString().trim().split("\\R");
		assertEquals(1, lines.length, out.toString());
		assertTrue(lines[0].startsWith("[cake-minecraft-mcp] ") && lines[0].contains("org/lwjgl/glfw/GLFW"), lines[0]);
	}
}

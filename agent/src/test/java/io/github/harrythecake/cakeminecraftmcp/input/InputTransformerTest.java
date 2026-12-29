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
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Opcodes;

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
				byte[] original = without(removedField, bytes.toByteArray());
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
	static final String DISPLAY = "org.lwjgl.opengl.Display";
	static final String MOUSE = "org.lwjgl.input.Mouse";
	static final String SDL = "org.lwjgl.sdl.";

	Hooks hooks = new Hooks(false, false);
	final Library glfw = new Library("org.lwjgl.glfw.");
	final Library lwjgl2 = new Library("org.lwjgl.input.", "org.lwjgl.opengl.");
	final Library sdl = new Library("org.lwjgl.sdl.", "org.lwjgl.PointerBuffer");

	/** Before anything is loaded. */
	void options(boolean quietStart, boolean ignoreInput) {
		hooks = new Hooks(quietStart, ignoreInput);
		install();
	}

	@BeforeEach
	void install() {
		hooks.install();
	}

	@AfterEach
	void remove() {
		Hooks.installed = null;
	}

	/** To make an older library from a stand-in. */
	String removedField;

	static byte[] without(String field, byte[] type) {
		if (field == null) return type;
		ClassWriter out = new ClassWriter(0);
		new ClassReader(type).accept(new ClassVisitor(Opcodes.ASM9, out) {
			@Override
			public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
				return name.equals(field) ? null : super.visitField(access, name, descriptor, signature, value);
			}
		}, 0);
		return out.toByteArray();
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
	void glfwTurnsTheWheelAndTypes() throws Exception {
		for (boolean ignore : new boolean[] {false, true}) {
			for (String kind : new String[] {"CharMods", "Char"}) { // the second since Minecraft 1.21.9
				options(false, ignore);
				Library glfw = new Library("org.lwjgl.glfw.");
				List<String> seen = new ArrayList<>();
				for (String one : new String[] {"CursorPos", "Scroll", "Key", kind}) {
					glfw.call(GLFW, "glfwSet" + one + "Callback", 7L,
							proxy(glfw, glfw.loadClass("org.lwjgl.glfw.GLFW" + one + "CallbackI"), args -> seen.add(one + Arrays.toString(args))));
				}
				Clicker clicker = Clicker.of(hooks);
				clicker.scroll(10, 20, -3);
				assertEquals("[CursorPos[7, 10.0, 20.0], Scroll[7, 0.0, -1.0], Scroll[7, 0.0, -1.0], Scroll[7, 0.0, -1.0]]", seen.toString());
				seen.clear();
				clicker.key(257, Clicker.SHIFT);
				assertEquals("[Key[7, 257, 0, 1, 1], Key[7, 257, 0, 0, 1]]", seen.toString());
				assertEquals((ignore ? "" : "32 ") + "340 344 ", keys(glfw));
				clicker.release();
				seen.clear();
				clicker.type("a\ud83c\udf70");
				String end = kind.equals("Char") ? "]" : ", 0]";
				assertEquals("[" + kind + "[7, 97" + end + ", " + kind + "[7, 127856" + end + "]", seen.toString());
			}
		}
	}

	static final String KEYBOARD = "org.lwjgl.input.Keyboard";

	/** What the game reads, as {@code type and data} of each event. */
	List<String> sent() throws Exception {
		@SuppressWarnings("unchecked")
		List<String> calls = (List<String>) sdl.get(SDL + "SDLEvents", "CALLS");
		List<String> copy = new ArrayList<>(calls);
		calls.clear();
		return copy;
	}

	@Test
	void sdlTurnsTheWheelAndTypes() throws Exception {
		Clicker clicker = clicker(sdl);
		clicker.scroll(10, 20, -2);
		String wheel = "1027 window 1090 x 0.0 y -1.0 mouse_x 10.0 mouse_y 20.0 integer_x 0 integer_y -1";
		assertEquals(Arrays.asList("move window 1090 x 10.0 y 20.0", wheel, wheel), sent());
		assertTrue(clicker.pending());
		readAll();
		assertFalse(clicker.pending());

		clicker.type("a\ud83c\udf70");
		assertEquals("[771 window 1090 text a\ud83c\udf70]", sent().toString());
		assertTrue(clicker.pending());
		readAll();
		assertFalse(clicker.pending());

		clicker.key(257, 0);
		assertEquals(Arrays.asList("768 window 1090 scancode 40 key 13 mod 0 down true", "769 window 1090 scancode 40 key 13 mod 0 down false"), sent());
		assertTrue(clicker.pending());
		readAll();
		clicker.key('A', Clicker.CTRL);
		assertEquals("768 window 1090 scancode 4 key 97 mod 64 down true", sent().get(0));
		clicker.key('0', Clicker.SHIFT);
		assertEquals("768 window 1090 scancode 39 key 48 mod 1 down true", sent().get(0));
		clicker.key(265, 0);
		assertEquals("768 window 1090 scancode 82 key 1073741906 mod 0 down true", sent().get(0));
		assertEquals(0, sdl.get(SDL + "SDL_Event", "open"));
	}

	void readAll() throws Exception {
		((Queue<?>) sdl.get(SDL + "SDLEvents", "QUEUE")).clear();
	}

	@Test
	void sdlHoldsModifierKeysUntilTheyAreReleased() throws Exception {
		for (boolean ignore : new boolean[] {false, true}) {
			options(false, ignore);
			Library sdl = new Library("org.lwjgl.sdl.", "org.lwjgl.PointerBuffer");
			Clicker clicker = clicker(sdl, SDL + "SDLEvents");
			clicker.click(1, 2, 0, Clicker.SHIFT);
			assertEquals((short) 1, sdl.call(SDL + "SDLKeyboard", "SDL_GetModState"));
			assertEquals("225 229 ", sdlKeys(sdl));
			clicker.key(257, Clicker.SHIFT | Clicker.CTRL);
			assertEquals((short) 65, sdl.call(SDL + "SDLKeyboard", "SDL_GetModState"));
			assertEquals("224 225 228 229 ", sdlKeys(sdl));
			clicker.release();
			assertEquals((short) (ignore ? 0 : 3), sdl.call(SDL + "SDLKeyboard", "SDL_GetModState"));
			assertEquals(ignore, sdlKeys(sdl).isEmpty());
		}
	}

	static String sdlKeys(Library sdl) throws Exception {
		ByteBuffer keys = (ByteBuffer) sdl.call(SDL + "SDLKeyboard", "SDL_GetKeyboardState");
		StringBuilder held = new StringBuilder();
		for (int key = 0; key < keys.remaining(); key++) if (keys.get(key) != 0) held.append(key).append(' ');
		return held.toString();
	}

	Clicker clicker(Library library, String loaded) throws Exception {
		library.loadClass(loaded);
		return Clicker.of(hooks);
	}

	/** What the game asks LWJGL 2 about a key event. */
	String readKey() throws Exception {
		if (!(Boolean) lwjgl2.call(KEYBOARD, "next")) return "nothing";
		return lwjgl2.call(KEYBOARD, "getEventKey") + " " + (int) (Character) lwjgl2.call(KEYBOARD, "getEventCharacter") + " " + lwjgl2.call(KEYBOARD, "getEventKeyState")
				+ " " + lwjgl2.call(KEYBOARD, "isRepeatEvent");
	}

	@Test
	@SuppressWarnings("unchecked")
	void lwjgl2Types() throws Exception {
		Clicker clicker = clicker(lwjgl2);
		((Queue<Integer>) lwjgl2.get(KEYBOARD, "REAL")).add(77);
		lwjgl2.call(KEYBOARD, "poll");
		clicker.type("h\u00e9");
		assertTrue(clicker.pending());
		assertEquals("0 104 true false", readKey());
		assertEquals("0 233 true false", readKey());
		assertFalse(clicker.pending());
		clicker.key(257, 0);
		assertEquals("28 13 true false", readKey());
		assertEquals("28 13 false false", readKey());
		clicker.key('A', Clicker.CTRL);
		assertEquals(true, lwjgl2.call(KEYBOARD, "isKeyDown", 29));
		assertEquals("30 0 true false", readKey()); // a letter types nothing
		assertEquals("30 0 false false", readKey());
		clicker.release();
		assertEquals("77 114 false true", readKey()); // then the real keyboard again
		assertEquals("nothing", readKey());
		int[][] codes = {{256, 1}, {258, 15}, {259, 14}, {261, 211}, {262, 205}, {263, 203}, {264, 208}, {265, 200}, {266, 201}, {267, 209}, {268, 199}, {269, 207}, {32, 57},
				{'Z', 44}, {'0', 11}, {'9', 10}};
		for (int[] code : codes) {
			clicker.key(code[0], 0);
			assertTrue(readKey().startsWith(code[1] + " "), code[0] + "");
			readKey();
		}
	}

	@Test
	void lwjgl2HoldsModifierKeysUntilTheyAreReleased() throws Exception {
		options(false, true);
		Clicker clicker = clicker(lwjgl2);
		clicker.click(1, 2, 0, Clicker.SHIFT);
		assertEquals("true true false false", keysDown(42, 54, 29, 157));
		clicker.release();
		assertEquals("false false false false", keysDown(42, 54, 29, 157));
		clicker.click(1, 2, 0, Clicker.CTRL);
		assertEquals("false false true true", keysDown(42, 54, 29, 157));
	}

	String keysDown(int... keys) throws Exception {
		List<String> down = new ArrayList<>();
		for (int key : keys) down.add(lwjgl2.call(KEYBOARD, "isKeyDown", key).toString());
		return String.join(" ", down);
	}

	/** Lists look where the pointer was in the last frame, so the wheel turns only after the game has drawn one. */
	@Test
	void lwjgl2MovesThePointerBeforeTheWheelTurns() throws Exception {
		Clicker clicker = clicker(lwjgl2);
		clicker.scroll(10, 20, 2);
		assertEquals("10 459", lwjgl2.call(MOUSE, "getX") + " " + lwjgl2.call(MOUSE, "getY"));
		assertEquals(false, lwjgl2.call(MOUSE, "next"));
		assertTrue(clicker.pending());
		Thread.sleep(200);
		for (int i = 0; i < 2; i++) {
			assertTrue(clicker.pending());
			assertEquals(true, lwjgl2.call(MOUSE, "next"));
			assertTrue(lwjgl2.call(MOUSE, "event").toString().startsWith("-1 false 10 459 0 0 120 "));
		}
		assertFalse(clicker.pending());
		assertEquals(false, lwjgl2.call(MOUSE, "next"));
		clicker.scroll(10, 20, -1);
		assertTrue(clicker.cancel());
		assertFalse(clicker.pending());
	}

	@Test
	void aWithdrawnLwjgl2TextNeverHappens() throws Exception {
		Clicker clicker = clicker(lwjgl2);
		clicker.type("ab");
		assertTrue(clicker.cancel());
		assertEquals("nothing", readKey());
		clicker.type("ab");
		readKey();
		assertFalse(clicker.cancel()); // half of it is in the game
		assertEquals("0 98 true false", readKey());
	}

	/** Screens ask GLFW for Shift and Ctrl themselves, others look at the callback's modifier bits. */
	@Test
	void modifierKeysAreHeldOnlyForTheClick() throws Exception {
		for (boolean ignore : new boolean[] {false, true}) {
			options(false, ignore);
			Library glfw = new Library("org.lwjgl.glfw.");
			glfw.loadClass(GLFW).getField("pressed").setInt(null, 65); // the author holds A
			List<String> seen = new ArrayList<>();
			String none = ignore ? "" : "65 ";
			Class<?> type = glfw.loadClass("org.lwjgl.glfw.GLFWMouseButtonCallbackI");
			glfw.call(GLFW, "glfwSetCursorPosCallback", 7L, proxy(glfw, glfw.loadClass("org.lwjgl.glfw.GLFWCursorPosCallbackI"), args -> {}));
			glfw.call(GLFW, "glfwSetMouseButtonCallback", 7L, proxy(glfw, type, args -> seen.add(args[3] + ": " + keys(glfw))));
			Clicker clicker = Clicker.of(hooks);
			assertEquals(none, keys(glfw));
			clicker.click(1, 2, 0, Clicker.SHIFT);
			assertEquals(none + "340 344 ", keys(glfw)); // the game may look later: until release
			clicker.release();
			assertEquals(none, keys(glfw));
			clicker.click(1, 2, 0, Clicker.CTRL);
			clicker.release();
			clicker.click(1, 2, 0, Clicker.SHIFT | Clicker.CTRL);
			clicker.release();
			clicker.click(1, 2, 0);
			assertEquals(Arrays.asList("1: " + none + "340 344 ", "1: " + none + "340 344 ", "2: " + none + "341 345 ", "2: " + none + "341 345 ",
					"3: " + none + "340 341 344 345 ", "3: " + none + "340 341 344 345 ", "0: " + none, "0: " + none), seen);
		}
	}

	static String keys(Library glfw) throws Exception {
		StringBuilder held = new StringBuilder();
		for (int key = 0; key < 400; key++) {
			if ((Integer) glfw.call(GLFW, "glfwGetKey", 7L, key) == 1) held.append(key).append(' ');
		}
		return held.toString();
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
		lwjgl2.call(MOUSE, "poll");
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
	void aQuietGlfwWindowStaysInTheBackground() throws Exception {
		options(true, false);
		assertEquals(7L, glfw.call(GLFW, "glfwCreateWindow", 854, 480, "title", 0L, 0L));
		assertEquals("[hint 20001 0, hint 2000c 0, create 854x480]", glfw.get(GLFW, "CALLS").toString());
	}

	/** LWJGL 3.1.6, for Minecraft 1.13, answers an unknown hint with an error the game sees. */
	@Test
	void anOldGlfwGetsNoHintItDoesNotKnow() throws Exception {
		options(true, false);
		removedField = "GLFW_FOCUS_ON_SHOW";
		glfw.call(GLFW, "glfwCreateWindow", 854, 480, "title", 0L, 0L);
		assertEquals("[hint 20001 0, create 854x480]", glfw.get(GLFW, "CALLS").toString());
	}

	@Test
	void aQuietSdlWindowStaysInTheBackground() throws Exception {
		options(true, false);
		assertEquals(90L, sdl.call(SDL + "SDLVideo", "SDL_CreateWindow", "title", 854, 480, 0L));
		assertEquals(91L, sdl.call(SDL + "SDLVideo", "SDL_CreateWindowWithProperties", 3));
		assertEquals("[SDL_WINDOW_ACTIVATE_WHEN_SHOWN=0, create 854x480, SDL_WINDOW_ACTIVATE_WHEN_SHOWN=0, create with 3]",
				sdl.get(SDL + "SDLVideo", "CALLS").toString());
	}

	@Test
	void aQuietLwjgl2WindowStaysInTheBackgroundUntilTheAuthorWantsIt() throws Exception {
		options(true, false);
		lwjgl2.call(DISPLAY, "create");
		assertEquals("[create 1 2, show 5 4]", lwjgl2.get(DISPLAY, "CALLS").toString()); // 4: show without activating
		lwjgl2.call(DISPLAY, "activate");
		assertEquals("[create 1 2, show 5 4, foreground 5, focus]", lwjgl2.get(DISPLAY, "CALLS").toString());
	}

	/** The game calls it right after it made the window, and Windows then activates that. */
	@Test
	void lwjgl2DoesNotActivateAWindowWhenItsFrameChanges() throws Exception {
		lwjgl2.call(DISPLAY, "setResizable", true);
		assertEquals("[position 5 854 " + 0x24 + "]", lwjgl2.get(DISPLAY, "CALLS").toString());

		options(true, false);
		Library quiet = new Library("org.lwjgl.input.", "org.lwjgl.opengl.");
		quiet.call(DISPLAY, "setResizable", true);
		assertEquals("[position 5 854 " + 0x34 + "]", quiet.get(DISPLAY, "CALLS").toString()); // 0x10: don't activate
	}

	/** Full screen needs a new window. If the author is playing, it has to be in front like the old one. */
	@Test
	void aNewLwjgl2WindowIsAsActiveAsTheOneBefore() throws Exception {
		options(true, false);
		lwjgl2.call(DISPLAY, "create");
		((List<?>) lwjgl2.get(DISPLAY, "CALLS")).clear();
		lwjgl2.call(DISPLAY, "setFullscreen", true);
		assertEquals("[destroy, create 1 2, show 5 4]", lwjgl2.get(DISPLAY, "CALLS").toString());
		lwjgl2.call(DISPLAY, "activate");
		((List<?>) lwjgl2.get(DISPLAY, "CALLS")).clear();
		lwjgl2.call(DISPLAY, "setFullscreen", false);
		assertEquals("[destroy, create 1 2, show 5 10, foreground 5, focus]", lwjgl2.get(DISPLAY, "CALLS").toString());
	}

	/** Windows start as always without the option, and without the hook. */
	@Test
	void withoutQuietStartNothingChanges() throws Exception {
		for (boolean hook : new boolean[] {true, false}) {
			options(!hook, false);
			if (!hook) remove();
			Library glfw = new Library("org.lwjgl.glfw.");
			glfw.call(GLFW, "glfwCreateWindow", 854, 480, "title", 0L, 0L);
			assertEquals("[create 854x480]", glfw.get(GLFW, "CALLS").toString());
			Library sdl = new Library("org.lwjgl.sdl.", "org.lwjgl.PointerBuffer");
			sdl.call(SDL + "SDLVideo", "SDL_CreateWindow", "title", 854, 480, 0L);
			sdl.call(SDL + "SDLVideo", "SDL_CreateWindowWithProperties", 3);
			assertEquals("[create 854x480, create with 3]", sdl.get(SDL + "SDLVideo", "CALLS").toString());
			Library lwjgl2 = new Library("org.lwjgl.input.", "org.lwjgl.opengl.");
			lwjgl2.call(DISPLAY, "create");
			lwjgl2.call(DISPLAY, "setFullscreen", true);
			assertEquals("[create 1 2, show 5 10, foreground 5, focus, destroy, create 1 2, show 5 10, foreground 5, focus]",
					lwjgl2.get(DISPLAY, "CALLS").toString());
		}
	}

	/** The author closed the window: asking the library about it could end the whole game. */
	@Test
	void aClosedGlfwWindowGetsNoClick() throws Exception {
		List<String> seen = new ArrayList<>();
		glfw.call(GLFW, "glfwSetCursorPosCallback", 7L, callback("GLFWCursorPosCallbackI", seen));
		glfw.call(GLFW, "glfwSetMouseButtonCallback", 7L, callback("GLFWMouseButtonCallbackI", seen));
		Clicker clicker = clicker(glfw);
		clicker.windowSize();
		glfw.call(GLFW, "glfwDestroyWindow", 3L); // another one
		clicker.windowSize();
		glfw.call(GLFW, "glfwDestroyWindow", 7L);
		assertEquals("NO_WINDOW", assertThrows(BridgeError.class, clicker::windowSize).code());
		assertEquals("NO_WINDOW", assertThrows(BridgeError.class, () -> clicker.click(1, 2, 0)).code());
		assertTrue(seen.isEmpty());
	}

	@Test
	@SuppressWarnings("unchecked")
	void ignoredGlfwInputNeverReachesTheGameButClicksDo() throws Exception {
		options(false, true);
		List<String> seen = new ArrayList<>();
		glfw.call(GLFW, "glfwSetCursorPosCallback", 7L, callback("GLFWCursorPosCallbackI", seen));
		glfw.call(GLFW, "glfwSetMouseButtonCallback", 7L, callback("GLFWMouseButtonCallbackI", seen));
		for (String kind : new String[] {"Scroll", "Key", "Char", "CharMods"}) {
			assertEquals(0L, glfw.call(GLFW, "nglfwSet" + kind + "Callback", 7L, 5L));
			assertEquals(5L, glfw.call(GLFW, "nglfwSet" + kind + "Callback", 7L, 6L), kind);
		}
		assertTrue(((Map<String, Long>) glfw.get(GLFW, "REGISTERED")).isEmpty(), "GLFW can still call the game");

		assertEquals(0, glfw.call(GLFW, "glfwGetKey", 7L, 32));
		assertEquals(0, glfw.call(GLFW, "glfwGetMouseButton", 7L, 0));
		assertEquals("0.0 0.0", cursor());
		clicker(glfw).click(10.5, 20, 1);
		assertEquals(Arrays.asList("[7, 10.5, 20.0]", "[7, 1, 1, 0]", "[7, 1, 0, 0]"), seen);
		assertEquals("10.5 20.0", cursor());
	}

	/** Asks in both ways GLFW offers, each with one value left out too. */
	String cursor() throws Exception {
		Method buffers = glfw.loadClass(GLFW).getMethod("glfwGetCursorPos", long.class, DoubleBuffer.class, DoubleBuffer.class);
		DoubleBuffer x = DoubleBuffer.allocate(3);
		DoubleBuffer y = DoubleBuffer.allocate(3);
		x.position(1); // LWJGL writes at the position and leaves it alone
		buffers.invoke(null, 7L, x, null);
		buffers.invoke(null, 7L, null, y);
		assertEquals(1, x.position());
		Method arrays = glfw.loadClass(GLFW).getMethod("glfwGetCursorPos", long.class, double[].class, double[].class);
		double[] x2 = {1};
		double[] y2 = {1};
		arrays.invoke(null, 7L, x2, null);
		arrays.invoke(null, 7L, null, y2);
		assertEquals(x.get(1) + " " + y.get(0), x2[0] + " " + y2[0]);
		return x2[0] + " " + y2[0];
	}

	/** Mods do that to see the input first, and call the game's callback themselves. */
	@Test
	void aModThatReplacesACallbackGetsTheClickAndThePreviousCallback() throws Exception {
		for (boolean ignore : new boolean[] {true, false}) {
			options(false, ignore);
			Library glfw = new Library("org.lwjgl.glfw.");
			List<String> game = new ArrayList<>();
			Class<?> type = glfw.loadClass("org.lwjgl.glfw.GLFWCursorPosCallbackI");
			Object[] previous = new Object[1];
			assertNull(glfw.call(GLFW, "glfwSetCursorPosCallback", 7L, proxy(glfw, type, args -> game.add("game " + args[1]))));
			assertNull(glfw.call(GLFW, "glfwSetCursorPosCallback", 8L, null), "from another window");
			previous[0] = glfw.call(GLFW, "glfwSetCursorPosCallback", 7L, proxy(glfw, type, args -> {
				game.add("mod " + args[1]);
				type.getMethod("invoke", long.class, double.class, double.class).invoke(previous[0], args);
			}));
			glfw.call(GLFW, "glfwSetMouseButtonCallback", 7L, proxy(glfw, glfw.loadClass("org.lwjgl.glfw.GLFWMouseButtonCallbackI"), args -> {}));
			Clicker.of(hooks).click(10, 20, 0);
			assertEquals("[mod 10.0, game 10.0]", game.toString());

			glfw.call(GLFW, "glfwDestroyWindow", 7L); // the next window may get the same number, but not the callbacks
			assertNull(glfw.call(GLFW, "glfwSetCursorPosCallback", 7L, null));
		}
	}

	interface Body {
		void run(Object[] args) throws Exception;
	}

	static Object proxy(Library library, Class<?> type, Body body) {
		return Proxy.newProxyInstance(library, new Class<?>[] {type}, (p, m, args) -> {
			body.run(args);
			return null;
		});
	}

	@Test
	@SuppressWarnings("unchecked")
	void ignoredSdlInputNeverReachesTheGameButClicksAndWindowEventsDo() throws Exception {
		options(false, true);
		Queue<int[]> queue = (Queue<int[]>) sdl.get(SDL + "SDLEvents", "QUEUE");
		for (int type : new int[] {0x300, 0x301, 0x302, 0x303, 0x307, 0x400, 0x401, 0x402, 0x403, 0x210}) queue.add(new int[] {type, 1});
		Clicker clicker = clicker(sdl);
		clicker.click(10.5, 20, 1);
		clicker.scroll(10.5, 20, 1);
		clicker.type("a");
		clicker.key(257, 0);
		for (int type : new int[] {0x100, 0x304, 0x401}) queue.add(new int[] {type, 0});

		Object event = sdl.call(SDL + "SDL_Event", "calloc");
		List<String> seen = new ArrayList<>();
		while ((Boolean) sdl.call(SDL + "SDLEvents", "SDL_PollEvent", event)) {
			seen.add(Integer.toHexString((Integer) event.getClass().getMethod("type").invoke(event)));
		}
		assertEquals("[210, 400, 401, 402, 400, 403, 303, 300, 301, 100, 304]", seen.toString());

		FloatBuffer x = FloatBuffer.allocate(1);
		FloatBuffer y = FloatBuffer.allocate(1);
		assertEquals(0, sdl.call(SDL + "SDLMouse", "SDL_GetMouseState", x, y));
		assertEquals("10.5 20.0", x.get(0) + " " + y.get(0)); // where the bridge clicked
		assertEquals(0, sdl.call(SDL + "SDLMouse", "SDL_GetMouseState", null, null));
		for (String moved : new String[] {"SDL_GetRelativeMouseState", "SDL_GetGlobalMouseState"}) {
			assertEquals(0, sdl.call(SDL + "SDLMouse", moved, x, y));
			assertEquals("0.0 0.0", x.get(0) + " " + y.get(0), moved);
		}
		ByteBuffer keys = (ByteBuffer) sdl.call(SDL + "SDLKeyboard", "SDL_GetKeyboardState");
		assertEquals(512, keys.remaining());
		for (int i = 0; i < 512; i++) assertEquals(0, keys.get(i));
		assertEquals((short) 0, sdl.call(SDL + "SDLKeyboard", "SDL_GetModState"));
	}

	@Test
	@SuppressWarnings("unchecked")
	void ignoredLwjgl2InputNeverReachesTheGameButClicksDo() throws Exception {
		options(false, true);
		((Queue<int[]>) lwjgl2.get(MOUSE, "REAL")).add(new int[] {0, 5, 6});
		((Queue<Integer>) lwjgl2.get("org.lwjgl.input.Keyboard", "REAL")).add(32);
		lwjgl2.call(MOUSE, "poll");
		lwjgl2.call("org.lwjgl.input.Keyboard", "poll");
		assertEquals(false, lwjgl2.call(MOUSE, "next"));
		assertEquals("false 0 0 0", lwjgl2.call(MOUSE, "polled"));
		assertEquals(false, lwjgl2.call("org.lwjgl.input.Keyboard", "next"));
		assertEquals(false, lwjgl2.call("org.lwjgl.input.Keyboard", "isKeyDown", 32));

		clicker(lwjgl2).click(10, 20, 0);
		lwjgl2.call(MOUSE, "poll");
		assertEquals(true, lwjgl2.call(MOUSE, "next"));
		assertTrue(lwjgl2.call(MOUSE, "event").toString().startsWith("0 true 10 459"));
		assertEquals(true, lwjgl2.call(MOUSE, "next"));
		assertEquals(false, lwjgl2.call(MOUSE, "next"));
		assertEquals("false 10 459 0", lwjgl2.call(MOUSE, "polled")); // the pointer stays where the bridge clicked
	}

	@Test
	@SuppressWarnings("unchecked")
	void withoutIgnoreInputTheRealInputArrives() throws Exception {
		for (boolean hook : new boolean[] {true, false}) {
			options(false, !hook);
			if (!hook) remove();
			Library glfw = new Library("org.lwjgl.glfw.");
			glfw.call(GLFW, "nglfwSetKeyCallback", 7L, 5L);
			assertEquals("{key 7=5}", glfw.get(GLFW, "REGISTERED").toString());
			assertEquals(1, glfw.call(GLFW, "glfwGetKey", 7L, 32));
			Library sdl = new Library("org.lwjgl.sdl.", "org.lwjgl.PointerBuffer");
			((Queue<int[]>) sdl.get(SDL + "SDLEvents", "QUEUE")).add(new int[] {0x300, 1});
			assertEquals(true, sdl.call(SDL + "SDLEvents", "SDL_PollEvent", sdl.call(SDL + "SDL_Event", "calloc")));
			assertEquals((short) 3, sdl.call(SDL + "SDLKeyboard", "SDL_GetModState"));
			Library lwjgl2 = new Library("org.lwjgl.input.", "org.lwjgl.opengl.");
			((Queue<Integer>) lwjgl2.get("org.lwjgl.input.Keyboard", "REAL")).add(32);
			lwjgl2.call("org.lwjgl.input.Keyboard", "poll");
			assertEquals(true, lwjgl2.call("org.lwjgl.input.Keyboard", "next"));
		}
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

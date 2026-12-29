package io.github.harrythecake.cakeminecraftmcp.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import io.github.harrythecake.cakeminecraftmcp.game.Game;
import io.github.harrythecake.cakeminecraftmcp.game.Names;
import io.github.harrythecake.cakeminecraftmcp.game.Screens;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ClickOperationsTest {
	final class FakeClicker extends Clicker {
		int[] size = {854, 480};
		boolean read = true;
		boolean crash;
		boolean canCancel = true;
		Runnable onClick = () -> { };
		int clicks;
		int cancelled;
		String last;
		int held;
		int slowSizeMs;

		@Override
		public int[] windowSize() {
			try {
				Thread.sleep(slowSizeMs);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			return size;
		}

		@Override
		public void click(double x, double y, int button) {
			click(x, y, button, 0);
		}

		@Override
		public void click(double x, double y, int button, int modifiers) {
			clicks++;
			last = x + " " + y + " " + button;
			held = modifiers;
			client.press(x, y, button);
			client.execute(onClick);
		}

		@Override
		public void scroll(double x, double y, double amount) {
			clicks++;
			last = "scroll " + x + " " + y + " " + amount;
		}

		@Override
		public void type(String text) {
			clicks++;
			last = "type " + text;
			client.execute(onClick);
		}

		@Override
		public void key(int key, int modifiers) {
			clicks++;
			last = "key " + key + " " + modifiers;
			held = modifiers;
			client.execute(onClick);
		}

		@Override
		public void release() {
			held = 0;
		}

		@Override
		public boolean pending() {
			if (crash) throw new IllegalStateException("broken");
			return !read;
		}

		@Override
		public boolean cancel() {
			cancelled++;
			return canCancel;
		}
	}

	final Minecraft client = new Minecraft();
	final FakeClicker clicker = new FakeClicker();
	final Map<String, Operation> operations = new HashMap<>();
	final Map<String, Object> corner = new HashMap<>();
	Thread main;
	Game game;

	@BeforeEach
	void start() {
		main = client.start();
		add(new Game(Names.load("1.20.4", "mojang"), client));
		Minecraft.useKeyboard(key -> (clicker.held & Clicker.SHIFT) != 0 && key == 340 || (clicker.held & Clicker.CTRL) != 0 && key == 341);
		corner.put("x", 1.0);
		corner.put("y", 1.0);
	}

	void add(Game game) {
		this.game = game;
		game.needs("screen", new Screens(game)::check);
		new ClickOperations(game, clicker, new Screens(game), 100).addTo(operations);
	}

	void show(Screen screen) {
		game.onMainThread(() -> {
			client.setScreen(screen);
			return null;
		});
	}

	/** Pairs of name and value. */
	static Map<String, Object> args(Object... pairs) {
		Map<String, Object> args = new HashMap<>();
		for (int i = 0; i < pairs.length; i += 2) args.put((String) pairs[i], pairs[i + 1]);
		return args;
	}

	Map<?, ?> click(Object... args) throws Exception {
		return (Map<?, ?>) operations.get("click").run(args(args));
	}

	String code(Object... args) {
		return assertThrows(BridgeError.class, () -> click(args), Arrays.toString(args)).code();
	}

	@AfterEach
	void end() {
		main.interrupt();
		Minecraft.useKeyboard(key -> false);
	}

	@Test
	void aMinimisedWindowGetsNoClick() {
		clicker.size = new int[] {0, 0};
		assertEquals("WINDOW_MINIMISED", assertThrows(BridgeError.class, () -> operations.get("click").run(corner)).code());
		assertEquals(0, clicker.clicks);
	}

	@Test
	void aClickTheGameNeverReadsIsAnError() {
		clicker.read = false;
		BridgeError e = assertThrows(BridgeError.class, () -> operations.get("click").run(corner));
		assertEquals("CLICK_NOT_READ", e.code());
		assertEquals(1, clicker.cancelled);
		assertTrue(e.getMessage().contains("was withdrawn"), e.getMessage());
	}

	@Test
	void aClickThatCannotBeWithdrawnSaysSo() {
		clicker.read = false;
		clicker.canCancel = false;
		BridgeError e = assertThrows(BridgeError.class, () -> operations.get("click").run(corner));
		assertTrue(e.getMessage().contains("may still happen"), e.getMessage());
	}

	@Test
	void everyFailedWaitWithdrawsTheClick() {
		clicker.crash = true;
		assertThrows(IllegalStateException.class, () -> operations.get("click").run(corner));
		assertEquals(1, clicker.cancelled);
	}

	@Test
	void aTextClicksTheWidgetThatHasIt() throws Exception {
		show(new Minecraft.TitleScreen());
		Map<?, ?> result = click("text", "options...");
		assertEquals("TitleScreen", ((Map<?, ?>) result.get("before")).get("screen"));
		assertEquals("OptionsScreen", ((Map<?, ?>) result.get("after")).get("screen"));
		assertEquals("{id=1.0, type=Button, text=Options..., x=149.0, y=110.0}", result.get("clicked").toString());
		assertEquals("298.0 220.0 0", clicker.last); // window pixels are twice as many
	}

	@Test
	void anIdClicksASlotWithShift() throws Exception {
		InventoryScreen inventory = new InventoryScreen(null);
		show(inventory);
		Screens screens = new Screens(game);
		new ClickOperations(game, clicker, screens, 100).addTo(operations);
		screens.read();
		assertEquals("Slot", ((Map<?, ?>) click("target", "1.s0", "shift", true, "button", 1.0).get("clicked")).get("type"));
		assertEquals("0 1 shift", inventory.clicked);
		click("target", "1.s0", "ctrl", true);
		assertEquals("0 0 ctrl", inventory.clicked);
		click("target", "1.s0", "shift", false, "ctrl", null);
		assertEquals("0 0", inventory.clicked);
		show(new Minecraft.OptionsScreen());
		assertEquals("SCREEN_CHANGED", code("target", "1.s0"));
		assertEquals(3, clicker.clicks);
	}

	@Test
	void pointsCountInWindowPixelsOrGuiCoordinates() throws Exception {
		assertFalse(click("x", 10.0, "y", 20.0).containsKey("clicked"));
		assertEquals("10.0 20.0 0", clicker.last);
		click("x", 10.0, "y", 20.0, "unit", "window");
		assertEquals("10.0 20.0 0", clicker.last);
		click("x", 10.0, "y", 20.0, "unit", "gui", "button", 2.0);
		assertEquals("20.0 40.0 2", clicker.last);
		assertEquals("BAD_REQUEST", code("x", 427.0, "y", 0.0, "unit", "gui"));
		assertEquals("BAD_REQUEST", code("x", 1.0, "y", 1.0, "unit", "miles"));
	}

	@Test
	void exactlyOneWayToSayWhere() {
		show(new Minecraft.TitleScreen());
		Object[][] wrong = {{}, {"x", 1.0}, {"target", "1.0", "text", "a"}, {"text", "Options...", "x", 1.0, "y", 1.0}, {"text", " "}, {"text", 5.0},
				{"target", null, "text", null}, {"text", "Options...", "shift", 1.0}, {"text", "Options...", "button", 7.0}};
		for (Object[] args : wrong) assertEquals("BAD_REQUEST", code(args), Arrays.toString(args));
		assertEquals("NO_SUCH_WIDGET", code("text", "Option"));
		assertEquals("WIDGET_INACTIVE", code("text", "Quit Game"));
		assertEquals(0, clicker.clicks);
	}

	Map<?, ?> run(String operation, Object... args) throws Exception {
		return (Map<?, ?>) operations.get(operation).run(args(args));
	}

	String codeOf(String operation, Object... args) {
		return assertThrows(BridgeError.class, () -> run(operation, args), operation + Arrays.toString(args)).code();
	}

	@Test
	void theWheelTurnsOverAPointOrTheMiddle() throws Exception {
		show(new Minecraft.TitleScreen());
		run("scroll", "amount", -3.0);
		assertEquals("scroll 427.0 240.0 -3.0", clicker.last);
		run("scroll", "amount", 1.0, "x", 10.0, "y", 20.0, "unit", "gui");
		assertEquals("scroll 20.0 40.0 1.0", clicker.last);
		assertEquals("Options...", ((Map<?, ?>) run("scroll", "amount", 1.0, "text", "Options...").get("at")).get("text"));
		assertEquals("scroll 298.0 220.0 1.0", clicker.last);
		for (Object[] wrong : new Object[][] {{}, {"amount", 0.0}, {"amount", 101.0}, {"amount", Double.NaN}, {"amount", 1.0, "x", 1.0},
				{"amount", 1.0, "x", 1.0, "y", 1.0, "text", "Options..."}, {"amount", 1.0, "x", 900.0, "y", 1.0}}) {
			assertEquals("BAD_REQUEST", codeOf("scroll", wrong), Arrays.toString(wrong));
		}
		assertEquals("Quit Game", ((Map<?, ?>) run("scroll", "amount", 1.0, "text", "Quit Game").get("at")).get("text")); // switched off, but the wheel works over it
		assertEquals(4, clicker.clicks);
	}

	@Test
	void theStatusSaysWhereTypingIsMissing() throws Exception {
		add(new Game(Names.load("26.4.1", "mojang"), client));
		assertEquals("[]", game.status().get("not_available").toString());
		add(new Game(Names.load("few", "mojang"), client));
		String missing = game.status().get("not_available").toString();
		assertTrue(missing.contains("operation=type") && !missing.contains("operation=scroll"), missing);
		assertEquals("NOT_ON_THIS_VERSION", codeOf("type", "key", "enter"));
		run("scroll", "amount", 1.0);
	}

	/** SDL and LWJGL 2 hand the click over later, and the game looks at the keys only then. */
	@Test
	void modifierKeysStayDownUntilTheGameHasReadTheClick() throws Exception {
		clicker.read = false;
		Thread reader = new Thread(() -> {
			try {
				Thread.sleep(50);
				client.execute(() -> {
					heldWhenRead = clicker.held;
					clicker.read = true;
				});
			} catch (InterruptedException e) {
				// test is over
			}
		});
		reader.start();
		run("click", "x", 1.0, "y", 1.0, "shift", true);
		assertEquals(Clicker.SHIFT, heldWhenRead);
		assertEquals(0, clicker.held);

		clicker.read = false;
		assertEquals("CLICK_NOT_READ", codeOf("click", "x", 1.0, "y", 1.0, "shift", true));
		game.onMainThread(() -> null);
		assertEquals(0, clicker.held);
	}

	volatile int heldWhenRead;

	/** The preparation can finish after the time limit. Then nobody waits for the click any more, and Shift must not stay down. */
	@Test
	void aClickThatIsPreparedTooLateIsNotSent() throws Exception {
		clicker.read = false;
		clicker.slowSizeMs = 700;
		add(new Game(Names.load("1.20.4", "mojang"), client, 300L));
		assertEquals("GAME_NOT_RESPONDING", codeOf("click", "x", 1.0, "y", 1.0, "shift", true));
		clicker.slowSizeMs = 0;
		Thread.sleep(700);
		assertEquals(0, clicker.held);
		assertEquals(0, clicker.clicks);
	}

	/** A connection can't be taken back, and only the author may use one. */
	@Test
	void theWayOntoAServerIsClosed() throws Exception {
		show(new DirectJoinServerScreen());
		assertEquals("MULTIPLAYER_REFUSED", codeOf("type", "text", "example.org"));
		assertEquals("MULTIPLAYER_REFUSED", codeOf("click", "x", 1.0, "y", 1.0));
		add(new Game(Names.load("1.20.4", "mojang"), client, true)); // the author allows other worlds, not servers
		assertEquals("MULTIPLAYER_REFUSED", codeOf("type", "key", "enter"));
		assertEquals(0, clicker.clicks);
	}

	/** The text is in the game by then, so it must not be typed again. */
	@Test
	void aFreezeAfterTypingSaysThatItWasSent() {
		show(new InventoryScreen(null) {
			@Override
			public GuiEventListener getFocused() {
				try {
					Thread.sleep(700);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				return null;
			}
		});
		add(new Game(Names.load("1.20.4", "mojang"), client, 300L));
		BridgeError e = assertThrows(BridgeError.class, () -> run("type", "text", "a"));
		assertTrue(e.getMessage().contains("was sent"), e.getMessage());
	}

	@Test
	void typingSaysWhereTheTextWent() throws Exception {
		InventoryScreen screen = new InventoryScreen(null);
		show(screen);
		assertTrue(run("type", "text", "hello").containsKey("focused"));
		assertEquals(null, run("type", "text", "hello").get("focused"));
		screen.setFocused(new EditBox(0, 0, "Name", "it is"));
		Map<?, ?> result = run("type", "text", " d\u00e9j\u00e0 \ud83c\udf70 ");
		assertEquals("type  d\u00e9j\u00e0 \ud83c\udf70 ", clicker.last);
		assertEquals("{type=EditBox, text=Name, value=it is}", result.get("focused").toString());
		assertEquals("InventoryScreen", ((Map<?, ?>) result.get("after")).get("screen"));
	}

	@Test
	void keysHaveNames() throws Exception {
		show(new InventoryScreen(null));
		run("type", "key", "Enter");
		assertEquals("key 257 0", clicker.last);
		run("type", "key", "page_down", "shift", true);
		assertEquals("key 267 1", clicker.last);
		assertEquals(0, clicker.held);
		run("type", "key", "a", "ctrl", true);
		assertEquals("key 65 2", clicker.last);
		run("type", "key", "7");
		assertEquals("key 55 0", clicker.last);
		clicker.onClick = () -> client.setScreen(null);
		assertEquals(null, ((Map<?, ?>) run("type", "key", "escape").get("after")).get("screen"));
	}

	/** In a world the game opens its pause menu then. */
	@Test
	void escapeNeedsNoScreen() throws Exception {
		client.level = new ClientLevel();
		client.singleplayer = true;
		run("type", "key", "escape");
		assertEquals("key 256 0", clicker.last);
		assertEquals("NO_SCREEN", codeOf("type", "key", "enter"));
	}

	@Test
	void whatCannotBeTypedIsRefused() {
		show(new InventoryScreen(null));
		char[] tooLong = new char[1001];
		Arrays.fill(tooLong, 'a');
		// f11 would change the author's settings, and with Ctrl these use the author's own clipboard or switch the narrator on
		for (Object[] wrong : new Object[][] {{}, {"text", "a", "key", "enter"}, {"text", ""}, {"text", "a\nb"}, {"text", "a\u007f"}, {"text", new String(tooLong)},
				{"text", "a", "ctrl", true}, {"text", "a", "shift", true}, {"key", "f11"}, {"key", "Entr"}, {"key", "c", "ctrl", true},
				{"key", "x", "ctrl", true}, {"key", "V", "ctrl", true}, {"key", "b", "ctrl", true}, {"key", "insert", "shift", true}}) {
			assertEquals("BAD_REQUEST", codeOf("type", wrong), Arrays.toString(wrong));
		}
		show(null);
		assertEquals("NO_SCREEN", codeOf("type", "text", "a"));
		client.overlay = new Object();
		assertEquals("GAME_LOADING", codeOf("type", "text", "a"));
		assertEquals("GAME_LOADING", codeOf("scroll", "amount", 1.0));
		assertEquals(0, clicker.clicks);
	}

	@Test
	void nothingIsTypedOrScrolledElsewhere() {
		client.level = new ClientLevel();
		show(new InventoryScreen(null));
		assertEquals("MULTIPLAYER_REFUSED", codeOf("type", "key", "enter"));
		assertEquals("MULTIPLAYER_REFUSED", codeOf("scroll", "amount", 1.0));
		client.singleplayer = true;
		client.worldFolder = "My World";
		assertEquals("OTHER_WORLD", codeOf("type", "key", "enter"));
		assertEquals("OTHER_WORLD", codeOf("scroll", "amount", 1.0));
		assertEquals(0, clicker.clicks);
	}

	@Test
	void nothingIsClickedOnAServer() {
		show(new Minecraft.TitleScreen());
		client.level = new ClientLevel();
		assertEquals("MULTIPLAYER_REFUSED", code("x", 1.0, "y", 1.0));
		assertEquals("MULTIPLAYER_REFUSED", code("text", "Options..."));
		assertEquals("MULTIPLAYER_REFUSED", assertThrows(BridgeError.class, () -> operations.get("window").run(args())).code());
		assertEquals(0, clicker.clicks);
	}

	@Test
	void nothingIsClickedInAnotherWorld() {
		client.level = new ClientLevel();
		client.singleplayer = true;
		client.worldFolder = "My World";
		show(new Minecraft.TitleScreen());
		assertEquals("OTHER_WORLD", code("x", 1.0, "y", 1.0));
		assertEquals("OTHER_WORLD", code("text", "Options..."));
		assertEquals(0, clicker.clicks);
	}

	/** The world is closed inside the click, and the game then forgets its tasks. */
	@Test
	void saveAndQuitIsNoFailure() throws Exception {
		clicker.onClick = () -> {
			try {
				Thread.sleep(50);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			client.dropAllTasks();
			client.setScreen(new Minecraft.TitleScreen());
		};
		Map<?, ?> result = click("x", 1.0, "y", 1.0, "shift", true);
		assertEquals("title", ((Map<?, ?>) result.get("after")).get("state"));
		assertEquals(0, clicker.held);
	}

	@Test
	void aTimeoutAfterTheClickSaysThatItWasSent() {
		clicker.canCancel = false;
		add(new Game(Names.load("1.20.4", "mojang"), client, 100));
		clicker.onClick = () -> {
			try {
				Thread.sleep(400);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		};
		BridgeError e = assertThrows(BridgeError.class, () -> click("x", 1.0, "y", 1.0));
		assertEquals("GAME_NOT_RESPONDING", e.code());
		assertTrue(e.getMessage().startsWith("The click was sent."), e.getMessage());
	}

	@Test
	void aTimeoutBeforeTheGameReadsTheClickSaysThatItWasWithdrawn() {
		add(new Game(Names.load("1.20.4", "mojang"), client, 100));
		clicker.read = false;
		clicker.onClick = () -> {
			try {
				Thread.sleep(400);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		};
		BridgeError e = assertThrows(BridgeError.class, () -> click("x", 1.0, "y", 1.0));
		assertEquals("GAME_NOT_RESPONDING", e.code());
		assertTrue(e.getMessage().startsWith("The click was withdrawn."), e.getMessage());
		assertEquals(1, clicker.cancelled);
	}

	@Test
	void aPointIsRefusedWhileTheGameLoads() {
		client.overlay = new Object();
		assertEquals("GAME_LOADING", code("x", 1.0, "y", 1.0));
		assertEquals(0, clicker.clicks);
	}

	@Test
	void statusSaysWhereClicksDoNotWork() {
		for (String version : new String[] {"1.20.1", "1.20.4", "1.21.1", "26.4.1"}) {
			add(new Game(Names.load(version, "mojang"), client));
			assertFalse(game.status().get("not_available").toString().contains("operation=click"), version);
		}
		add(new Game(Names.load("1.12.2", "mcp"), client));
		assertTrue(game.status().get("not_available").toString().contains("operation=click"));
	}

	/** Where the names for screens are missing. */
	@Test
	void anotherVersionStillClicksAPoint() throws Exception {
		add(new Game(Names.load("few", "mojang"), client));
		click("x", 10.0, "y", 20.0, "unit", "gui");
		assertEquals("20.0 40.0 0", clicker.last);
		add(new Game(Names.load("1.12.2", "mcp"), client));
		clicker.clicks = 0;
		click("x", 10.0, "y", 20.0);
		assertEquals("10.0 20.0 0", clicker.last);
		assertEquals("NOT_ON_THIS_VERSION", code("text", "Options..."));
		assertEquals("NOT_ON_THIS_VERSION", code("target", "1.0"));
		assertEquals("NOT_ON_THIS_VERSION", code("x", 1.0, "y", 1.0, "unit", "gui"));
		assertEquals(1, clicker.clicks);
	}

	@Test
	void modifierKeysAreReleasedEvenIfTheClickFails() throws Exception {
		clicker.crash = true;
		assertThrows(IllegalStateException.class, () -> click("x", 1.0, "y", 1.0, "shift", true));
		game.onMainThread(() -> null);
		assertEquals(0, clicker.held);
	}
}

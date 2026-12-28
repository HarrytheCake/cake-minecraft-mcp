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

		@Override
		public int[] windowSize() {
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

	/** 1.12.2 to 26.4.1 have no names for screens yet. */
	@Test
	void anotherVersionStillClicksAPoint() throws Exception {
		add(new Game(Names.load("1.20.1", "mojang"), client));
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

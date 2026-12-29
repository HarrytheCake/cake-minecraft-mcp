package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiListExtended;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import oldgame.OldMinecraft;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 1.12.2, where screens, commands and the player work in other ways. */
class OldVersionTest {
	/** Its text box and its list are only in its own fields. */
	static class SettingsScreen extends GuiScreen {
		static final GuiTextField SHARED = new GuiTextField("of all screens", false);

		static class Row implements GuiListExtended.IGuiListEntry {
			private final GuiButton change;

			Row(int index) {
				change = index == 1 ? null : new GuiButton(150, 32 + 4 - 10 + index * 25, "key " + index);
				if (change != null) change.y += 1;
			}
		}

		private final GuiTextField name = new GuiTextField("New World", true);
		private final GuiTextField gone = null;
		protected final GuiListExtended list = new GuiListExtended() {
			@Override
			protected int getSize() {
				return 9;
			}

			@Override
			public IGuiListEntry getListEntry(int index) {
				return new Row(index);
			}
		};

		SettingsScreen() {
			buttonList.add(new GuiButton(100, 200, "Done"));
			buttonList.add(new GuiButton(100, 170, "Hidden"));
			buttonList.get(1).visible = false;
		}
	}

	static class MoreSettings extends SettingsScreen {}

	final OldMinecraft client = new OldMinecraft();
	final Game game = new Game(Names.load("1.12.2", "mcp"), client, 1000);
	final Map<String, Operation> operations = new HashMap<>();
	Thread main;

	@BeforeEach
	void start() {
		client.openWorld();
		main = client.start();
		new GameOperations(game, new Screens(game, 0), 300).addTo(operations);
		new Call(game, Collections.singletonList("example.mod"), 500).addTo(operations);
	}

	@AfterEach
	void end() {
		main.interrupt();
	}

	Map<?, ?> run(String operation, Object... pairs) throws Exception {
		Map<String, Object> args = new HashMap<>();
		for (int i = 0; i < pairs.length; i += 2) args.put((String) pairs[i], pairs[i + 1]);
		return (Map<?, ?>) operations.get(operation).run(args);
	}

	String code(String operation, Object... pairs) {
		return assertThrows(BridgeError.class, () -> run(operation, pairs)).code();
	}

	void show(GuiScreen screen) {
		game.onMainThread(() -> {
			client.displayGuiScreen(screen);
			return null;
		});
	}

	@SuppressWarnings("unchecked")
	static List<String> lines(Object entries, String... keys) {
		return ((List<Map<String, Object>>) entries).stream().map(e -> Arrays.stream(keys).map(k -> "" + e.get(k)).collect(Collectors.joining(" "))).collect(Collectors.toList());
	}

	@Test
	void allNamesAreThere() {
		List<?> missing = (List<?>) game.status().get("not_available");
		assertEquals("[]", missing.stream().map(m -> ((Map<?, ?>) m).get("operation")).collect(Collectors.toList()).toString());
		assertEquals("in_world", game.status().get("state"));
		assertTrue(game.status().get("tick") instanceof Long);
	}

	@Test
	void opensOnlyTheBridgesCopyOfAWorld() throws Exception {
		assertEquals("WORLD_OPEN", code("open_world"));
		client.closeWorld();
		Path marker = Paths.get("saves", "cake-minecraft-mcp", "cake-minecraft-mcp-copy.txt");
		byte[] text = Files.readAllBytes(marker); // made by the build
		Files.delete(marker);
		try {
			assertEquals("OTHER_WORLD", code("open_world"));
		} finally {
			Files.write(marker, text);
		}
		assertEquals("title", game.status().get("state"));
		assertEquals(Collections.emptyMap(), run("open_world")); // longer than the bridge waits for an answer
		for (int i = 0; i < 300 && client.opened.isEmpty(); i++) Thread.sleep(10);
		assertEquals("[cake-minecraft-mcp as cake-minecraft-mcp with null]", client.opened.toString());
		assertEquals("in_world", game.status().get("state"));
	}

	/** Handing over work waits there until the task before it is done. */
	@Test
	void aLongCallHoldsUpNothingElse() throws Exception {
		assertEquals("GAME_NOT_RESPONDING", code("call", "class", "example.mod.Machine", "method", "sleep", "args", Collections.singletonList(3000.0)));
		for (int i = 0; i < 2; i++) {
			assertEquals("GAME_NOT_RESPONDING", code("call", "class", "example.mod.Machine", "method", "nothing"));
			assertEquals("in_world", game.status().get("state"));
		}
		long begin = System.nanoTime();
		Thread slow = new Thread(() -> code("call", "class", "example.mod.Machine", "method", "sleep", "args", Collections.singletonList(3000.0), "thread", "client"));
		slow.start();
		Thread.sleep(200);
		assertEquals("GAME_NOT_RESPONDING", assertThrows(BridgeError.class, game::status).code());
		game.later(() -> { });
		assertTrue(System.nanoTime() - begin < 2_000_000_000L, "waited for the task before it");
		slow.join();
	}

	@Test
	void theWorldIsOpenedOnlyOnce() throws Exception {
		client.closeWorld();
		Thread busy = new Thread(() -> game.onMainThread(() -> { // so both requests are checked before the first one opens the world
			Thread.sleep(300);
			return null;
		}));
		busy.start();
		Thread.sleep(100);
		Runnable open = () -> {
			try {
				game.openWorld();
			} catch (BridgeError e) {
				// the second one may be refused at once
			}
		};
		Thread[] both = {new Thread(open), new Thread(open)};
		for (Thread one : both) one.start();
		for (Thread one : both) one.join();
		Thread.sleep(3000);
		assertEquals("[cake-minecraft-mcp as cake-minecraft-mcp with null]", client.opened.toString());
	}

	@Test
	void aScreenShowsButtonsTextBoxesAndListRows() throws Exception {
		show(new MoreSettings());
		Map<?, ?> screen = run("screen");
		assertEquals("MoreSettings", screen.get("screen"));
		assertNull(screen.get("title"));
		assertEquals("427 240", screen.get("width") + " " + screen.get("height"));
		// the row without a button stands for itself; the list ends at 132, so its last rows are hidden
		assertEquals(Arrays.asList("GuiButton Done 100 200 200 20 null", "GuiTextField  100 60 200 20 New World", "GuiButton key 0 150 27 200 20 null", "Row  92 51 220 21 null",
				"GuiButton key 2 150 77 200 20 null", "GuiButton key 3 150 102 200 20 null", "GuiButton key 4 150 127 200 20 null"),
				lines(screen.get("widgets"), "type", "text", "x", "y", "width", "height", "value"));
	}

	@Test
	void theFocusIsInTheTextBoxThatSaysSo() {
		show(new MoreSettings());
		Screens screens = new Screens(game, 0);
		screens.checkFocus();
		assertEquals("{type=GuiTextField, text=, value=New World}", game.onMainThread(screens::focused).toString());
		show(new GuiMainMenu());
		assertNull(game.onMainThread(screens::focused));
	}

	@Test
	void slotsShowTheirItems() throws Exception {
		GuiContainer chest = new GuiContainer();
		chest.inventorySlots.inventorySlots.add(new Slot(8, 18, new ItemStack("stone", 5)));
		chest.inventorySlots.inventorySlots.add(new Slot(26, 18, new ItemStack("air", 0)));
		show(chest);
		assertEquals(Arrays.asList("133 55 minecraft:stone A stone 5", "151 55 null null null"), lines(run("screen").get("slots"), "x", "y", "item", "name", "count"));
	}

	@Test
	void opensAndClosesScreens() throws Exception {
		assertEquals("GuiContainer", ((Map<?, ?>) run("open_screen", "key", "key.inventory").get("after")).get("screen"));
		assertNull(((Map<?, ?>) run("open_screen", "close", true).get("after")).get("screen"));
		assertEquals("GuiMainMenu", ((Map<?, ?>) run("open_screen", "class", "net.minecraft.client.gui.GuiMainMenu").get("after")).get("screen"));
		assertEquals("NO_SCREEN_OPENED", code("open_screen", "close", true)); // it ignores Esc
	}

	@Test
	void aCommandGoesThroughTheChatWithItsSlash() throws Exception {
		run("command", "command", "/time set day");
		run("command", "command", "say hi");
		assertEquals("[/time set day, /say hi]", client.sent.toString());
	}

	@Test
	void turnsToABlockAndUsesIt() throws Exception {
		Map<?, ?> result = run("use", "block", Arrays.asList(0.0, 65.0, 3.0), "sneak", true);
		assertEquals("{type=block, block=[0, 65, 3], side=north, is=minecraft:chest[facing=north]}", result.get("looking_at").toString());
		assertEquals("[BLOCK sneaking]", client.used.toString());
		assertEquals(0, client.player.rotationYaw, 0.01);
		assertFalse(client.gameSettings.sneak.pressed);
		client.player.rotationYaw = 90;
		assertEquals("{type=nothing}", run("use").get("looking_at").toString());
		client.cow = true;
		assertEquals("{type=entity, is=minecraft:cow, name=Bessie}", run("use").get("looking_at").toString());
		assertEquals("NOT_IN_SIGHT", code("use", "block", Arrays.asList(5.0, 65.0, 3.0)));
	}

	@Test
	void callsABlockEntityOfTheServer() throws Exception {
		Map<String, Object> on = Collections.singletonMap("block_entity", Arrays.asList(1.0, 65.0, 2.0));
		assertEquals("example.mod.Machine", client.getIntegratedServer().world.machine.getClass().getName());
		assertEquals(45, run("call", "method", "add", "args", Collections.singletonList(5.0), "on", on).get("value"));
		assertEquals("NO_BLOCK_ENTITY", code("call", "field", "energy", "on", on, "thread", "client"));
		assertEquals("Hello Bob @Server thread", run("call", "class", "example.mod.Machine", "method", "hello", "args", Collections.singletonList("Bob")).get("value"));
	}
}

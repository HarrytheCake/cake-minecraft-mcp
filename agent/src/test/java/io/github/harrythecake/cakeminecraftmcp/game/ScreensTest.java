package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.Json;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractSelectionList;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ScreensTest {
	/** A mod's screen. The bridge must not take its fields for those of Screen. */
	static class ModScreen extends Screen {
		final String title = "mine";

		ModScreen() {
			super("Mod");
		}
	}

	/** A panel that isn't a widget itself. */
	static class Panel implements ContainerEventHandler {
		final List<GuiEventListener> children;

		Panel(GuiEventListener... children) {
			this.children = new ArrayList<>(Arrays.asList(children));
		}

		@Override
		public List<? extends GuiEventListener> children() {
			return children;
		}
	}

	static class WorldList extends ObjectSelectionList<WorldList.Row> {
		static class Row extends ObjectSelectionList.Entry<Row> {
			final Component narration;

			Row(String narration) {
				this.narration = narration == null ? null : Component.literal(narration);
			}

			@Override
			public Component getNarration() {
				return narration;
			}
		}

		WorldList(int rows) {
			super(0, 40, 427, 100, 36);
			for (int i = 0; i < rows; i++) children().add(new Row("World " + i));
		}
	}

	/** Rows with buttons, like the list of keys. */
	static class KeyList extends AbstractSelectionList<KeyList.Row> {
		static class Row extends AbstractSelectionList.Entry<Row> implements ContainerEventHandler {
			final List<GuiEventListener> children = new ArrayList<>();

			@Override
			public List<? extends GuiEventListener> children() {
				return children;
			}
		}

		KeyList() {
			super(0, 40, 427, 100, 36);
		}
	}

	final Minecraft client = new Minecraft();
	final Game game = new Game(Names.load("1.20.4", "mojang"), client);
	final Screens screens = new Screens(game, 0);
	final ModScreen screen = new ModScreen();
	Thread main;

	@BeforeEach
	void start() {
		main = client.start();
		show(screen);
	}

	@AfterEach
	void end() {
		main.interrupt();
	}

	void show(Screen next) {
		game.onMainThread(() -> {
			client.setScreen(next);
			return null;
		});
	}

	/** Through JSON, as the server gets it. */
	@SuppressWarnings("unchecked")
	Map<String, Object> read() throws Exception {
		return (Map<String, Object>) Json.parse(Json.write(screens.read()));
	}

	@SuppressWarnings("unchecked")
	List<Map<String, Object>> widgets() throws Exception {
		return (List<Map<String, Object>>) read().get("widgets");
	}

	List<Object> texts() throws Exception {
		return widgets().stream().map(w -> w.get("text")).collect(Collectors.toList());
	}

	Screens.Spot byId(String id) {
		return game.act(() -> screens.byId(id, false));
	}

	Screens.Spot byText(String text) {
		return game.act(() -> screens.byText(text, false));
	}

	static String code(org.junit.jupiter.api.function.Executable e) {
		return assertThrows(BridgeError.class, e).code();
	}

	/** Newer versions have lists like that. */
	@Test
	void rowsCanHaveDifferentHeights() throws Exception {
		screen.add(new WorldList(3) {
			@Override
			protected int getRowTop(int index) {
				return 50 + index * index * 10;
			}

			@Override
			protected int getRowBottom(int index) {
				return getRowTop(index + 1);
			}
		});
		assertEquals("[50 10, 60 30, 90 50]", widgets().stream().filter(w -> w.get("type").equals("Row"))
				.map(w -> ((Number) w.get("y")).intValue() + " " + ((Number) w.get("height")).intValue()).collect(Collectors.toList()).toString());
	}

	@Test
	void namesOf1204Fit() throws Exception {
		screens.check();
		for (String key : new String[] {"widget.x", "list.row_top", "slot.item", "screen.title", "client.gui_width", "row.class"}) {
			assertEquals("NOT_ON_THIS_VERSION", code(() -> new Screens(new Game(NamesTest.changed(key, "gone"), client)).check()), key);
		}
	}

	/** Until 1.17 only the registry knows an item's name. */
	@Test
	void theRegistryCanNameAnItem() throws Exception {
		Names names = NamesTest.changed("slot.item", "getItem().getItem()", "registry.class", "net.minecraft.core.Registry", "registry.items", "ITEM", "registry.key", "getKey");
		Screens screens = new Screens(new Game(names, client), 0);
		screens.check();
		InventoryScreen inventory = new InventoryScreen(null);
		inventory.menu().slots.add(new Slot(8, 18, new ItemStack(new Item("minecraft:dirt"), 3, "Dirt")));
		inventory.menu().slots.add(new Slot(26, 18, new ItemStack(new Item(null), 1, "Nameless")));
		show(inventory);
		List<?> slots = (List<?>) screens.read().get("slots");
		int last = slots.size() - 1;
		assertEquals("minecraft:dirt", ((Map<?, ?>) slots.get(last - 1)).get("item"));
		assertFalse(((Map<?, ?>) slots.get(last)).containsKey("item"));
		assertEquals("NOT_ON_THIS_VERSION", code(() -> new Screens(new Game(NamesTest.changed("registry.class", "net.minecraft.core.Registry", "registry.items", "ITEM",
				"registry.key", "gone"), client)).check()));
	}

	/** 1.16.5: rows are there, but don't say what is on them. */
	@Test
	void aRowMayHaveNoText() throws Exception {
		Screens screens = new Screens(new Game(NamesTest.changed("row.text", null), client), 0);
		screens.check();
	}

	@Test
	void listsWidgetsWithTextAndPosition() throws Exception {
		screen.add(new Button(10, 20, 100, 20, "Options...", () -> {}));
		screen.add(new Button(10, 50, 100, 20, "Quit", () -> {})).active = false;
		screen.add(new Button(10, 80, "Hidden")).visible = false;
		screen.add(new EditBox(10, 110, "World Name", "New World"));
		assertEquals("{\"screen\":\"ModScreen\",\"class\":\"" + ModScreen.class.getName() + "\",\"title\":\"Mod\",\"width\":427,\"height\":240,\"widgets\":["
				+ "{\"id\":\"1.0\",\"type\":\"Button\",\"text\":\"Options...\",\"x\":10,\"y\":20,\"width\":100,\"height\":20,\"active\":true},"
				+ "{\"id\":\"1.1\",\"type\":\"Button\",\"text\":\"Quit\",\"x\":10,\"y\":50,\"width\":100,\"height\":20,\"active\":false},"
				+ "{\"id\":\"1.2\",\"type\":\"EditBox\",\"text\":\"World Name\",\"x\":10,\"y\":110,\"width\":100,\"height\":20,\"active\":true,\"value\":\"New World\"}"
				+ "],\"slots\":[],\"more\":0}", Json.write(screens.read()));
	}

	@Test
	void noScreenIsAnAnswerToo() throws Exception {
		client.level = new ClientLevel();
		client.singleplayer = true;
		show(null);
		assertEquals("{\"screen\":null,\"class\":null,\"title\":null,\"width\":427,\"height\":240,\"widgets\":[],\"slots\":[],\"more\":0}",
				Json.write(screens.read()));
		assertEquals("SCREEN_CHANGED", code(() -> byId("1.0")));
		assertEquals("NO_SUCH_WIDGET", code(() -> byText("Options...")));
	}

	@Test
	void isRefusedOnAServer() throws Exception {
		client.level = new ClientLevel();
		assertEquals("MULTIPLAYER_REFUSED", code(() -> screens.read()));
	}

	@Test
	void findsWidgetsInsideContainers() throws Exception {
		screen.add(new Panel(new Button(0, 0, "a"), new Panel(new Button(0, 20, "b")), new Button(0, 40, "c")));
		Button twice = screen.add(new Button(0, 60, "d"));
		screen.add(new Panel(twice));
		assertEquals("[a, b, c, d]", texts().toString());
	}

	@Test
	void widgetsNobodyCanSeeAreLeftOut() throws Exception {
		screen.add(new Button(500, 0, "right of the screen"));
		screen.add(new Button(0, -20, "above it"));
		screen.add(new Button(0, 0, 0, 20, "no size", () -> {}));
		screen.add(new Button(Integer.MAX_VALUE, 0, "far away"));
		screen.add(new Button(-90, 0, "partly"));
		assertEquals("[partly]", texts().toString());
		assertEquals(0.0, read().get("more"));
		assertEquals(5.0, byText("partly").x); // the middle of what is on the screen, which is 10 wide
	}

	@Test
	void rowsOfAListHaveTheirNarrationAndScroll() throws Exception {
		WorldList list = screen.add(new WorldList(1000));
		list.children().get(1).toString();
		assertEquals("[, World 0, World 1, World 2]", texts().toString()); // the list itself has no text
		Map<String, Object> row = widgets().get(1);
		assertEquals("Row", row.get("type"));
		assertEquals("105.0 44.0 220.0 36.0", row.get("x") + " " + row.get("y") + " " + row.get("width") + " " + row.get("height"));
		list.scroll = 36 * 500 + 20;
		assertEquals("[, World 500, World 501, World 502, World 503]", texts().toString());
		Screens.Spot first = byText("world 500"); // only its lower part shows
		assertEquals(50.0, first.y); // from 40, where the list begins, to 60
	}

	@Test
	void anOlderListKnowsItsOwnArea() throws Exception {
		WorldList list = screen.add(new WorldList(1000));
		list.y1 = 100;
		Screens old = new Screens(new Game(Names.load("1.20.1", "mojang"), client));
		assertEquals("[, World 0, World 1]", ((List<?>) ((Map<?, ?>) Json.parse(Json.write(old.read()))).get("widgets")).stream()
				.map(w -> ((Map<?, ?>) w).get("text")).collect(Collectors.toList()).toString());
	}

	@Test
	void rowsWithButtonsShowThoseInstead() throws Exception {
		KeyList list = screen.add(new KeyList());
		for (int i = 0; i < 5; i++) {
			KeyList.Row row = new KeyList.Row();
			row.children.add(new Button(300, 45 + 36 * i, 50, 20, "key " + i, () -> {}));
			list.children().add(row);
		}
		list.children().add(1, new KeyList.Row()); // a heading: neither text nor buttons
		list.children().get(0).children.add(new Button(300, 25, 50, 14, "outside the list", () -> {}));
		assertEquals("[, key 0, , key 1]", texts().toString());
	}

	/** Buttons in rows that were never drawn have no real position, so their row decides. */
	@Test
	void buttonsInRowsScrolledAwayAreLeftOut() throws Exception {
		KeyList list = screen.add(new KeyList());
		for (int i = 0; i < 5; i++) {
			KeyList.Row row = new KeyList.Row();
			row.children.add(new Button(300, 45, 50, 20, "key " + i, () -> {}));
			list.children().add(row);
		}
		assertEquals("[, key 0, key 1, key 2]", texts().toString());
	}

	@Test
	void listsSlotsWithTheirItems() throws Exception {
		InventoryScreen inventory = new InventoryScreen(null);
		inventory.menu().slots.add(new Slot(44, 84, new ItemStack(new Item(null), 1, "Never registered")));
		inventory.menu().slots.add(new Slot(62, 84, null)); // broken
		inventory.menu().slots.add(null);
		inventory.menu().slots.add(new Slot(80, 84, new ItemStack(new Item("a:b"), 2, "B")) {
			@Override
			public boolean isActive() {
				return false;
			}
		});
		show(inventory);
		assertEquals("[{\"id\":\"1.s0\",\"index\":0,\"x\":133,\"y\":121,\"item\":\"minecraft:stone\",\"name\":\"Stone\",\"count\":64},"
				+ "{\"id\":\"1.s1\",\"index\":1,\"x\":151,\"y\":121},"
				+ "{\"id\":\"1.s3\",\"index\":3,\"x\":169,\"y\":121,\"name\":\"Never registered\",\"count\":1},"
				+ "{\"id\":\"1.s4\",\"index\":4,\"x\":187,\"y\":121}]", Json.write(screens.read().get("slots")));
		Screens.Spot slot = byId("1.s0");
		assertEquals("141.0 129.0 {id=1.s0, type=Slot, text=Stone, x=141.0, y=129.0}", slot.x + " " + slot.y + " " + slot.clicked);
		assertEquals("", byId("1.s1").clicked.get("text"));
	}

	@Test
	void aBrokenWidgetDoesNotHideTheOthers() throws Exception {
		screen.add(new Button(0, 0, null)); // no text at all
		screen.add(new Button(0, 20, "x") {
			@Override
			public Component getMessage() {
				throw new IllegalStateException("broken");
			}
		});
		screen.add(new Button(0, 40, "x") {
			@Override
			public Component getMessage() {
				return () -> null;
			}
		});
		screen.add(new Button(0, 60, "x") {
			@Override
			public Component getMessage() {
				return new Component() {
					@Override
					public String getString() {
						return getString(); // contains itself
					}
				};
			}
		});
		screen.add(new Button(0, 80, "x") {
			@Override
			public int getX() {
				throw new NoSuchMethodError("made for another version");
			}
		});
		screen.add(null);
		screen.add(new Panel() {
			@Override
			public List<? extends GuiEventListener> children() {
				throw new IllegalStateException("broken");
			}
		});
		screen.add(new Panel() {
			@Override
			public List<? extends GuiEventListener> children() {
				return null;
			}
		});
		screen.add(new EditBox(0, 80, "box", null));
		screen.add(new WorldList(1)).children().add(0, new WorldList.Row(null));
		screen.add(new Button(0, 200, "fine"));
		assertEquals("[, , , , box, , , World 0, fine]", texts().toString());
		assertEquals(2.0, read().get("more")); // the button without a position and the panel that can't be read
		assertEquals("", widgets().get(4).get("value"));
	}

	@Test
	void aTitleThatFailsIsEmpty() throws Exception {
		show(new Screen(null) {});
		assertEquals("", read().get("title"));
		show(new Screen("x") {
			@Override
			public Component getTitle() {
				throw new IllegalStateException("broken");
			}
		});
		assertEquals("", read().get("title"));
	}

	@Test
	void endlessNestingEnds() throws Exception {
		Panel itself = new Panel();
		itself.children.add(itself);
		screen.add(itself);
		screen.add(new Panel() {
			@Override
			public List<? extends GuiEventListener> children() {
				return Arrays.asList(copy(), copy()); // new ones each time
			}

			Panel copy() {
				Panel outer = this;
				return new Panel() {
					@Override
					public List<? extends GuiEventListener> children() {
						return outer.children();
					}
				};
			}
		});
		screen.add(new Button(0, 0, "after it"));
		Map<String, Object> read = read();
		assertTrue((Double) read.get("more") > 0, read.toString());
	}

	@Test
	void aDeepButHonestScreenIsReadToTheEnd() throws Exception {
		GuiEventListener at = new Button(0, 0, "deep");
		for (int i = 0; i < 40; i++) at = new Panel(at);
		screen.add((Panel) at);
		assertEquals("[deep]", texts().toString());
	}

	@Test
	void hugeScreensAreCutAndSaySo() throws Exception {
		for (int i = 0; i < 350; i++) screen.add(new Button(0, 0, "b" + i));
		Map<String, Object> read = read();
		assertEquals(200, ((List<?>) read.get("widgets")).size());
		assertEquals(150.0, read.get("more"));
		assertEquals("Button", byText("b349").clicked.get("type")); // it can be clicked all the same

		for (int i = 0; i < 100_000; i++) screen.add(new Button(0, 0, "c"));
		assertEquals(100_150.0, read().get("more"));
	}

	@Test
	void aHugeListIsReadQuickly() throws Exception {
		WorldList list = screen.add(new WorldList(200_000));
		list.scroll = 36 * 199_000;
		long start = System.nanoTime();
		assertTrue(texts().contains("World 199000"));
		assertTrue(System.nanoTime() - start < 5_000_000_000L);
	}

	@Test
	void longTextsAreCut() throws Exception {
		String text = String.join("", Collections.nCopies(100_000, "x"));
		screen.add(new Button(0, 0, text));
		assertEquals(501, texts().get(0).toString().length());
		assertEquals(1.0, widgets().size() * 1.0);
		assertEquals("Button", byText(text).clicked.get("type"));
		assertEquals("Button", byText(texts().get(0).toString()).clicked.get("type"));
	}

	@Test
	void aTargetIsFoundWhereItIsNow() throws Exception {
		Button button = screen.add(new Button(10, 20, 100, 20, "Options...", () -> {}));
		assertEquals("1.0", widgets().get(0).get("id"));
		button.setX(50);
		button.setY(100);
		Screens.Spot spot = byId("1.0");
		assertEquals("100.0 110.0 {id=1.0, type=Button, text=Options..., x=100.0, y=110.0}", spot.x + " " + spot.y + " " + spot.clicked);
	}

	@Test
	void olderSnapshotsOfTheSameScreenStayValid() throws Exception {
		screen.add(new Button(0, 0, "a"));
		assertEquals("1.0", widgets().get(0).get("id"));
		assertEquals("2.0", widgets().get(0).get("id"));
		assertEquals("1.0", byId("1.0").clicked.get("id"));
		for (int i = 0; i < 30; i++) read();
		assertEquals("SCREEN_CHANGED", code(() -> byId("1.0"))); // but not for ever
	}

	@Test
	void aTargetThatIsGoneIsAnError() throws Exception {
		Button button = screen.add(new Button(0, 0, "a"));
		read();
		button.visible = false;
		assertEquals("SCREEN_CHANGED", code(() -> byId("1.0")));
		button.visible = true;
		byId("1.0");
		button.active = false;
		assertEquals("WIDGET_INACTIVE", code(() -> byId("1.0")));
		button.active = true;
		show(screen); // the same screen, but with new widgets
		screen.add(new Button(0, 0, "a"));
		assertEquals("SCREEN_CHANGED", code(() -> byId("1.0")));
		show(new ModScreen());
		assertEquals("SCREEN_CHANGED", code(() -> byId("1.0")));
	}

	@Test
	void anIdNobodyGaveOutIsAnError() throws Exception {
		screen.add(new Button(0, 0, "a"));
		read();
		assertEquals("SCREEN_CHANGED", code(() -> byId("2.0")));
		assertEquals("NO_SUCH_WIDGET", code(() -> byId("1.1")));
		assertEquals("NO_SUCH_WIDGET", code(() -> byId("1.s0")));
		for (String wrong : new String[] {"1", "1.", "a", "1.x3", "1.0.0", "-1.0", "99999999999.0"}) {
			assertEquals("BAD_REQUEST", code(() -> byId(wrong)), wrong);
		}
	}

	@Test
	void textMustNameExactlyOneWidget() throws Exception {
		screen.add(new Button(0, 0, "Options..."));
		screen.add(new Button(0, 20, "Done"));
		screen.add(new Button(0, 40, "done"));
		screen.add(new Button(0, 60, "Off")).active = false;
		screen.add(new Button(0, 80, "Hidden")).visible = false;
		screen.add(new Button(0, 100, ""));
		Screens.Spot spot = byText(" OPTIONS... ");
		assertEquals("50.0 10.0", spot.x + " " + spot.y);
		assertEquals("Options...", spot.clicked.get("text"));
		byId(spot.clicked.get("id").toString());

		BridgeError several = assertThrows(BridgeError.class, () -> byText("DONE"));
		assertEquals("SEVERAL_WIDGETS", several.code());
		List<String> ids = Arrays.stream(several.getMessage().split("[^0-9.]+")).filter(t -> t.matches("\\d+\\.\\d+")).collect(Collectors.toList());
		assertEquals(2, ids.size(), several.getMessage());
		assertEquals("30.0", String.valueOf(byId(ids.get(0)).y));
		assertEquals("50.0", String.valueOf(byId(ids.get(1)).y));

		assertEquals("WIDGET_INACTIVE", code(() -> byText("off")));
		BridgeError none = assertThrows(BridgeError.class, () -> byText("Option"));
		assertEquals("NO_SUCH_WIDGET", none.code());
		assertTrue(none.getMessage().contains("\"Options...\", \"Done\", \"done\", \"Off\""), none.getMessage());
		assertFalse(none.getMessage().contains("Hidden"));
		assertEquals("NO_SUCH_WIDGET", code(() -> byText("Hidden")));
	}

	@Test
	void theErrorListsAtMostTwentyTexts() throws Exception {
		for (int i = 10; i < 60; i++) screen.add(new Button(0, 0, "text " + i));
		String message = assertThrows(BridgeError.class, () -> byText("x")).getMessage();
		assertTrue(message.contains("\"text 29\"") && !message.contains("\"text 30\""), message);
	}

	/** While it loads, the game shows its own overlay and ignores every click. */
	@Test
	void aLoadingGameIgnoresClicks() throws Exception {
		screen.add(new Button(0, 0, "a"));
		read();
		client.overlay = new Object();
		assertEquals("GAME_LOADING", code(() -> byId("1.0")));
		assertEquals("GAME_LOADING", code(() -> byText("a")));
	}

	@Test
	void aClosedScreenIsNotKeptInMemory() throws Exception {
		Button button = new Button(0, 0, "a");
		ModScreen closed = new ModScreen();
		show(closed);
		closed.add(button);
		read();
		byText("a");
		WeakReference<Object> screenRef = new WeakReference<>(closed);
		WeakReference<Object> buttonRef = new WeakReference<>(button);
		show(new ModScreen());
		closed = null;
		button = null;
		for (int i = 0; i < 100 && (screenRef.get() != null || buttonRef.get() != null); i++) {
			System.gc();
			Thread.sleep(20);
		}
		assertNull(screenRef.get());
		assertNull(buttonRef.get());
	}

	/** Buttons in list rows get their position only when they are drawn. */
	@Test
	void afterAnActionTheNextReadWaitsForANewFrame() throws Exception {
		Screens patient = new Screens(game, 200);
		patient.read();
		long start = System.nanoTime();
		patient.changed();
		patient.read();
		assertTrue(System.nanoTime() - start >= 200_000_000L);
	}

	@Test
	void aWidgetThatIsAlsoAContainerIsListedWithItsChildren() throws Exception {
		class Both extends AbstractWidget implements ContainerEventHandler {
			Both() {
				super(0, 0, 200, 50, Component.literal("both"));
			}

			@Override
			public List<? extends GuiEventListener> children() {
				return Collections.singletonList(new Button(0, 0, "child"));
			}
		}
		Both both = screen.add(new Both());
		assertEquals("[both, child]", texts().toString());
		both.visible = false;
		assertEquals("[]", texts().toString());
	}
}

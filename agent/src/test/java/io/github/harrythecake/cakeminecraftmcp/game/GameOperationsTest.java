package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GameOperationsTest {
	final Minecraft client = new Minecraft();
	final Map<String, Operation> operations = new HashMap<>();
	Game game;
	Thread main;

	@BeforeEach
	void start() {
		main = client.start();
		use(new Game(Names.load("1.20.4", "mojang"), client, 1000));
	}

	void use(Game game) {
		this.game = game;
		new GameOperations(game, new Screens(game, 0), 200).addTo(operations);
	}

	@AfterEach
	void end() {
		main.interrupt();
		FabricLoader.Impl.MODS.clear();
	}

	void enterWorld() {
		client.level = new ClientLevel();
		client.player = new LocalPlayer();
		client.singleplayer = true;
	}

	void show(Screen screen) {
		game.onMainThread(() -> {
			client.setScreen(screen);
			return null;
		});
	}

	/** An operation with pairs of name and value. */
	Map<?, ?> run(String operation, Object... pairs) throws Exception {
		Map<String, Object> args = new HashMap<>();
		for (int i = 0; i < pairs.length; i += 2) args.put((String) pairs[i], pairs[i + 1]);
		return (Map<?, ?>) operations.get(operation).run(args);
	}

	BridgeError error(String operation, Object... pairs) {
		return assertThrows(BridgeError.class, () -> run(operation, pairs), operation + Arrays.toString(pairs));
	}

	String code(String operation, Object... pairs) {
		return error(operation, pairs).code();
	}

	static Object at(Map<?, ?> result, String when) {
		return ((Map<?, ?>) result.get(when)).get("screen");
	}

	@Test
	void aCommandGoesTheWayOfTheChatScreen() throws Exception {
		enterWorld();
		assertEquals(Collections.emptyMap(), run("command", "command", "time set day"));
		run("command", "command", " /time set night ");
		run("command", "command", "//wand"); // WorldEdit
		assertEquals("[time set day @main, time set night @main, /wand @main]", client.player.connection.commands.toString());
	}

	/** 1.19.2: the shorter way refuses every command with a message in it, and only says so in its result. */
	@Test
	void aCommandCanNeedASecondArgument() throws Exception {
		use(new Game(NamesTest.changed("client.connection", "player", "connection.command", "commandSigned", "connection.command_args", "line,null"), client, 1000));
		enterWorld();
		assertEquals("[]", missing("command"));
		run("command", "command", "say hello");
		assertEquals("[signed say hello with null]", client.player.connection.commands.toString());
	}

	/** Operations with this name among those that don't work here. */
	String missing(String operation) {
		return ((List<?>) game.status().get("not_available")).stream().map(m -> ((Map<?, ?>) m).get("operation")).filter(operation::equals).collect(Collectors.toList()).toString();
	}

	/** Before 1.20 the game can't start with a world. */
	@Test
	void eachVersionOpensAWorldInItsOwnWay() throws Exception {
		String[][] ways = {{"loadLevel", "name", "[cake-minecraft-mcp]"}, {"createWorldOpenFlows().loadLevel", "screen,name", "[cake-minecraft-mcp after TitleScreen]"}};
		show(new Minecraft.TitleScreen());
		for (String[] way : ways) {
			client.opened.clear();
			use(new Game(NamesTest.changed("client.open_world", way[0], "client.open_world_args", way[1]), client, 1000));
			assertEquals("[]", missing("open_world"));
			run("open_world");
			for (int i = 0; i < 300 && client.opened.isEmpty(); i++) Thread.sleep(10);
			assertEquals(way[2], client.opened.toString());
		}
		use(new Game(NamesTest.changed("client.open_world", "loadLevel", "client.open_world_args", "screen,name"), client, 1000));
		assertEquals("[open_world]", missing("open_world"));
	}

	/** The author's own worlds are none of an agent's business. */
	@Test
	void inAnotherWorldOnlyLookingAndClosingWork() throws Exception {
		enterWorld();
		client.worldFolder = "My World";
		assertEquals("OTHER_WORLD", code("command", "command", "time set day"));
		assertEquals("OTHER_WORLD", code("open_screen", "key", "key.inventory"));
		assertEquals("OTHER_WORLD", code("open_screen", "class", "net.minecraft.client.Minecraft$OptionsScreen"));
		assertTrue(client.player.connection.commands.isEmpty());
		assertNull(run("screen").get("screen"));
		show(new Minecraft.OptionsScreen());
		assertEquals("OptionsScreen", run("screen").get("screen"));
		assertNull(at(run("open_screen", "close", true), "after"));
	}

	/** The game's own server ends the connection for some of these. */
	@Test
	void aCommandNobodyCouldTypeIsRefused() {
		enterWorld();
		String tooLong = String.join("", Collections.nCopies(256, "x"));
		for (Object wrong : new Object[] {null, "", " ", "/", "say a\nsay b", "say \u00a7c", "say \u007f", 5.0, tooLong}) {
			assertEquals("BAD_REQUEST", code("command", "command", wrong), String.valueOf(wrong));
		}
		assertTrue(client.player.connection.commands.isEmpty());
	}

	@Test
	void aCommandNeedsAWorldOfOnePlayer() {
		assertEquals("NOT_IN_WORLD", code("command", "command", "time set day"));
		enterWorld();
		client.singleplayer = false;
		assertEquals("MULTIPLAYER_REFUSED", code("command", "command", "time set day"));
		assertTrue(client.player.connection.commands.isEmpty());
	}

	@Test
	void aKeyOpensItsScreen() throws Exception {
		enterWorld();
		Map<?, ?> result = run("open_screen", "key", "key.inventory");
		assertNull(at(result, "before"));
		assertEquals("InventoryScreen", at(result, "after"));
	}

	@Test
	void aBrokenKeyMappingDoesNotHideTheOthers() throws Exception {
		enterWorld();
		client.options.keyMappings[2] = client.options.keyInventory;
		client.options.keyMappings[1] = null;
		client.options.keyMappings[0] = new KeyMapping("broken") {
			@Override
			public String getName() {
				throw new IllegalStateException("broken");
			}
		};
		assertEquals("InventoryScreen", at(run("open_screen", "key", "key.inventory"), "after"));
	}

	@Test
	void aKeyIsRefusedWhereTheGameIgnoresIt() {
		assertEquals("NOT_IN_WORLD", code("open_screen", "key", "key.inventory"));
		enterWorld();
		show(new Minecraft.OptionsScreen());
		assertEquals("SCREEN_OPEN", code("open_screen", "key", "key.inventory"));
		show(null);
		client.overlay = new Object();
		assertEquals("GAME_LOADING", code("open_screen", "key", "key.inventory"));
		client.overlay = null;
		game.onMainThread(() -> null);
		assertNull(client.screen);
	}

	@Test
	void anUnknownKeyNamesSimilarOnes() {
		enterWorld();
		BridgeError e = error("open_screen", "key", "key.inventroy");
		assertEquals("NO_SUCH_KEY", e.code());
		assertTrue(e.getMessage().contains(": key.inventory,"), e.getMessage());
		assertTrue(error("open_screen", "key", "Inventory").getMessage().contains(": key.inventory,"));
	}

	@Test
	void aKeyWithoutAScreenIsAnErrorAndNotPressedLater() throws Exception {
		enterWorld();
		assertEquals("NO_SCREEN_OPENED", code("open_screen", "key", "key.jump"));
		game.onMainThread(() -> null);
		assertFalse(client.options.keyJump.consumeClick());

		// a game that is busy for longer than the bridge waits
		client.overlay = null;
		CountDownLatch thaw = new CountDownLatch(1);
		Thread freeze = new Thread(() -> {
			try {
				Thread.sleep(100);
				client.execute(() -> {
					try {
						thaw.await();
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
				});
			} catch (InterruptedException e) {
				// test is over
			}
		});
		freeze.start();
		assertEquals("GAME_NOT_RESPONDING", code("open_screen", "key", "key.jump"));
		thaw.countDown();
		game.onMainThread(() -> null);
		game.onMainThread(() -> null);
		assertFalse(client.options.keyJump.consumeClick());
	}

	public static class NoParent extends Screen {
		public NoParent() {
			super("a");
		}
	}

	public static class NeedsMore extends Screen {
		public NeedsMore(String text) {
			super(text);
		}
	}

	public static class Hidden extends Screen {
		Hidden() {
			super("a");
		}
	}

	public abstract static class Unfinished extends Screen {
		public Unfinished() {
			super("a");
		}
	}

	public static class FailsAtOnce extends Screen {
		static final Object BROKEN = Integer.valueOf("x");

		public FailsAtOnce() {
			super("a");
		}
	}

	public static class FailsLater extends Screen {
		public FailsLater() {
			super("a");
		}

		@Override
		protected void init() {
			throw new IllegalStateException("broken");
		}
	}

	@Test
	void aClassOpensWithTheCurrentScreenAsItsParent() throws Exception {
		show(new Minecraft.TitleScreen());
		Screen title = client.screen;
		Map<?, ?> result = run("open_screen", "class", "net.minecraft.client.Minecraft$OptionsScreen");
		assertEquals("TitleScreen", at(result, "before"));
		assertEquals("OptionsScreen", at(result, "after"));
		assertSame(title, ((Minecraft.OptionsScreen) client.screen).parent);
		assertEquals("NoParent", at(run("open_screen", "class", NoParent.class.getName()), "after"));
		Screen first = client.screen;
		assertEquals("NoParent", at(run("open_screen", "class", NoParent.class.getName()), "after")); // a second one of the same class
		assertTrue(first != client.screen);
	}

	@Test
	void otherClassesAreRefusedAndTheOldScreenStays() {
		show(new Minecraft.TitleScreen());
		Screen title = client.screen;
		for (String name : new String[] {"net.minecraft.Gone", "no class", "java.lang.String", NeedsMore.class.getName(), Hidden.class.getName(),
				Unfinished.class.getName(), FailsAtOnce.class.getName(), FailsAtOnce.class.getName(), FailsLater.class.getName(),
				InventoryScreen.class.getName()}) {
			assertEquals("UNSUPPORTED_SCREEN", code("open_screen", "class", name), name);
			assertSame(title, client.screen, name);
		}
	}

	@Test
	void closingGoesWhereEscWouldGo() throws Exception {
		show(new Minecraft.TitleScreen());
		assertEquals("UNSUPPORTED_SCREEN", code("open_screen", "close", true)); // ignores Esc
		show(new Minecraft.OptionsScreen(client.screen));
		assertEquals("TitleScreen", at(run("open_screen", "close", true), "after"));
		enterWorld();
		show(new InventoryScreen(null));
		assertNull(at(run("open_screen", "close", true), "after"));
		assertEquals("NO_SCREEN_OPENED", code("open_screen", "close", true)); // there is none
	}

	@Test
	void aScreenThatStaysIsAnError() {
		show(new NoParent() {
			@Override
			public void onClose() {
				// asks its user first
			}
		});
		assertEquals("NO_SCREEN_OPENED", code("open_screen", "close", true));
	}

	@Test
	void exactlyOneWayToOpenAScreen() {
		for (Object[] wrong : new Object[][] {{}, {"close", false}, {"key", "a", "class", "b"}, {"key", "a", "close", true}, {"key", 1.0}, {"close", "yes"}}) {
			assertEquals("BAD_REQUEST", code("open_screen", wrong), Arrays.toString(wrong));
		}
	}

	@Test
	void nothingHappensOnAServer() {
		enterWorld();
		client.singleplayer = false;
		for (Object[] args : new Object[][] {{"key", "key.inventory"}, {"class", NoParent.class.getName()}, {"close", true}}) {
			assertEquals("MULTIPLAYER_REFUSED", code("open_screen", args));
		}
		assertEquals("MULTIPLAYER_REFUSED", code("mods"));
		assertEquals("MULTIPLAYER_REFUSED", code("screen"));
		assertNull(client.screen);
	}

	@Test
	void listsTheModsOfFabric() throws Exception {
		FabricLoader.Impl.add("minecraft", "1.20.4");
		FabricLoader.Impl.add("cakeprobe", "1.0.0+a");
		FabricLoader.Impl.MODS.add(null);
		FabricLoader.Impl.MODS.add(() -> null);
		FabricLoader.Impl.MODS.add(() -> {
			throw new IllegalStateException("broken");
		});
		assertEquals("{count=5, mods=[cakeprobe 1.0.0+a, minecraft 1.20.4]}", run("mods").toString());
		for (int i = 0; i < 400; i++) FabricLoader.Impl.add("mod" + i, "1");
		assertEquals(405, run("mods").get("count"));
		assertEquals(300, ((List<?>) run("mods").get("mods")).size());
	}

	@Test
	void anotherLoaderCannotBeAsked() throws Exception {
		ThreadPoolExecutor other = new ThreadPoolExecutor(1, 1, 1, TimeUnit.SECONDS, new LinkedBlockingQueue<>()); // its class loader has no Fabric
		use(new Game(Names.load("1.20.4", "mojang"), other));
		assertEquals("NOT_ON_THIS_VERSION", code("mods"));
		other.shutdown();
	}

	/** Clicks work there too, so an agent can get into the list of worlds, where nothing but closing is allowed. */
	@Test
	void everyNewerVersionCanCloseAScreen() throws Exception {
		client.titleWithoutWorld = true;
		for (String version : new String[] {"1.20.1", "1.20.4", "1.21.1", "26.4.1"}) {
			use(new Game(Names.load(version, "mojang"), client));
			for (Screen screen : new Screen[] {new SelectWorldScreen(), new ConfirmScreen()}) { // the second ignores Esc
				game.onMainThread(() -> {
					client.setScreen(screen);
					return null;
				});
				assertEquals("TitleScreen", ((Map<?, ?>) run("open_screen", "close", true).get("after")).get("screen"), version);
			}
		}
		use(new Game(Names.load("1.12.2", "mcp"), client));
		assertTrue(game.status().get("not_available").toString().contains("operation=close_screen"));
		assertEquals("NOT_ON_THIS_VERSION", code("open_screen", "close", true));
	}

	@Test
	void aVersionWithoutTheNamesSaysSo() {
		use(new Game(Names.load("few", "mojang"), client));
		List<?> missing = (List<?>) game.status().get("not_available");
		assertEquals("[screen, command, open_screen, use]", Arrays.toString(missing.stream().map(m -> ((Map<?, ?>) m).get("operation")).toArray()));
		assertEquals("NOT_ON_THIS_VERSION", code("screen"));
		assertEquals("NOT_ON_THIS_VERSION", code("command", "command", "time set day"));
		assertEquals("NOT_ON_THIS_VERSION", code("open_screen", "key", "key.inventory"));
		for (String version : new String[] {"1.20.1", "1.20.4", "1.21.1", "26.4.1"}) {
			use(new Game(Names.load(version, "mojang"), client));
			assertEquals(Collections.emptyList(), game.status().get("not_available"), version);
		}
	}
}

package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerReconfigScreen;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GameTest {
	final Minecraft client = new Minecraft();
	final Game game = new Game(Names.load("1.20.4", "mojang"), client, 200);
	Thread main;

	@BeforeEach
	void run() {
		main = new Thread(() -> {
			try {
				client.run();
			} catch (InterruptedException e) {
				// test is over
			}
		}, "main");
		main.setDaemon(true);
		main.start();
	}

	@AfterEach
	void end() {
		main.interrupt();
	}

	@Test
	void overlayMeansStarting() {
		client.overlay = new Object();
		client.level = new ClientLevel();
		assertEquals("starting", game.status().get("state"));
	}

	@Test
	void levelMeansInWorld() {
		client.level = new ClientLevel();
		client.screen = new Minecraft.OptionsScreen();
		client.singleplayer = true;
		assertEquals("in_world", game.status().get("state"));
		assertEquals("OptionsScreen", game.status().get("screen"));
		assertEquals(true, game.status().get("singleplayer"));
	}

	@Test
	void titleScreen() {
		client.screen = new Minecraft.TitleScreen();
		assertEquals("title", game.status().get("state"));
		assertEquals(false, game.status().get("singleplayer"));
	}

	@Test
	void nothingYetMeansStarting() {
		assertEquals("starting", game.status().get("state"));
		assertNull(game.status().get("screen"));
	}

	@Test
	void anotherScreenIsAMenu() {
		client.screen = new Minecraft.OptionsScreen();
		assertEquals("menu", game.status().get("state"));
	}

	@Test
	void aLoadingScreenComesBeforeTheWorld() {
		client.screen = new LevelLoadingScreen() {}; // a mod's own version of it
		assertEquals("loading_world", game.status().get("state"));
		client.level = new ClientLevel();
		assertEquals("loading_world", game.status().get("state"));
		client.overlay = new Object();
		assertEquals("starting", game.status().get("state"));
	}

	@Test
	void aVersionWithoutLoadingScreensInItsNamesReportsNone() {
		client.screen = new LevelLoadingScreen();
		assertEquals("menu", with("client.loading_screens", null).status().get("state"));
		client.level = new ClientLevel();
		assertEquals("in_world", with("client.loading_screens", null).status().get("state"));
	}

	@Test
	void theTimeOfTheWorld() {
		assertNull(game.status().get("tick"));
		client.level = new ClientLevel();
		client.level.time = 1234;
		assertEquals(1234L, game.status().get("tick"));
		assertNull(with("client.tick", null).status().get("tick"));
	}

	@Test
	void onlyAWorldWithoutItsServerIsMultiplayer() {
		assertEquals(false, game.status().get("multiplayer"));
		client.level = new ClientLevel();
		assertEquals(true, game.status().get("multiplayer"));
		client.singleplayer = true;
		assertEquals(false, game.status().get("multiplayer"));
		assertNull(with("client.singleplayer", null).status().get("multiplayer"));
		assertNull(with("client.level", null).status().get("multiplayer"));
	}

	@Test
	void actionsAreRefusedOnAServerAndIfNobodyCanTell() {
		boolean[] ran = {false};
		client.level = new ClientLevel();
		for (Game refusing : new Game[] {game, with("client.singleplayer", null), with("client.level", "gone")}) {
			assertEquals("MULTIPLAYER_REFUSED", assertThrows(BridgeError.class, () -> refusing.act(() -> ran[0] = true)).code());
		}
		assertFalse(ran[0]);
		client.singleplayer = true;
		assertEquals("done", game.act(() -> "done"));
	}

	String changing(Game game) {
		boolean[] ran = {false};
		try {
			game.change(() -> ran[0] = true);
			assertTrue(ran[0]);
			return "ok";
		} catch (BridgeError e) {
			assertFalse(ran[0]);
			return e.code();
		}
	}

	@Test
	void onlyTheCopiedWorldIsChanged() {
		assertEquals("ok", changing(game)); // the menus
		client.level = new ClientLevel();
		assertEquals("MULTIPLAYER_REFUSED", changing(game));
		client.singleplayer = true;
		assertEquals("ok", changing(game));
		client.worldFolder = "My World";
		assertEquals("OTHER_WORLD", changing(game));
		assertEquals("done", game.act(() -> "done")); // looking is fine
		client.level = null; // still loading or being saved
		assertEquals("OTHER_WORLD", changing(game));
		assertEquals("ok", changing(new Game(NamesTest.changed("a", "b"), client, true)));
	}

	@Test
	void aWorldNobodyKnowsIsNotChanged() {
		client.level = new ClientLevel();
		client.singleplayer = true;
		assertEquals("OTHER_WORLD", changing(with("client.world_folder", null)));
		assertEquals("OTHER_WORLD", changing(with("client.world_folder", "gone()")));
	}

	@Test
	void theListOfWorldsIsNotClicked() {
		client.screen = new SelectWorldScreen() {}; // it has a Delete button
		assertEquals("OTHER_WORLD", changing(game));
		assertEquals("ok", changing(new Game(NamesTest.changed("a", "b"), client, true)));
	}

	/** They show before a world is open, so nobody can say which world they are about. */
	@Test
	void questionsAboutAWorldAreNotAnswered() {
		client.screen = new ConfirmScreen() {};
		assertEquals("OTHER_WORLD", changing(game));
		assertEquals("ok", changing(new Game(NamesTest.changed("a", "b"), client, true)));
		client.level = new ClientLevel();
		client.singleplayer = true;
		assertEquals("ok", changing(game)); // in our world a mod may ask what it likes
	}

	/** The author deletes the marker to keep the world, or has one with this name. */
	@Test
	void aWorldWithoutOurMarkerIsNotOurs() throws Exception {
		client.level = new ClientLevel();
		client.singleplayer = true;
		Path marker = Paths.get("saves", "cake-minecraft-mcp", "cake-minecraft-mcp-copy.txt");
		byte[] text = Files.readAllBytes(marker); // made by the build
		Files.delete(marker);
		try {
			assertEquals("OTHER_WORLD", changing(game));
		} finally {
			Files.write(marker, text);
		}
		assertEquals("ok", changing(game));
	}

	/** Every names file of the agent, as version-set. */
	static List<String> files() throws Exception {
		Path folder = Paths.get(Names.class.getResource("/names/26.4.1-mojang.properties").toURI()).getParent();
		try (java.util.stream.Stream<Path> all = Files.list(folder)) {
			List<String> found = all.map(f -> f.getFileName().toString().replace(".properties", "")).sorted().collect(java.util.stream.Collectors.toList());
			assertTrue(found.size() > 30, found.toString());
			return found;
		}
	}

	static Names file(String name) {
		int dash = name.lastIndexOf('-');
		return Names.load(name.substring(0, dash), name.substring(dash + 1));
	}

	/** 1.16.5 is 1016005. */
	static int number(String file) {
		int number = 0;
		String[] parts = file.substring(0, file.lastIndexOf('-')).split("\\.");
		for (int i = 0; i < 3; i++) number = number * 1000 + (i < parts.length ? Integer.parseInt(parts[i]) : 0);
		return number;
	}

	static void has(String all, String file, String... screens) {
		for (String screen : screens) assertTrue(("," + all + ",").contains(screen + ","), file + " lacks " + screen);
	}

	/** Whether these classes exist is checked against the real games by the names check. */
	@Test
	void everyVersionKnowsTheScreensThatChangeWorlds() throws Exception {
		for (String file : files()) {
			Names names = file(file);
			String all = names.get("client.world_screens") + "," + names.get("client.world_questions");
			if (file.endsWith("-mcp")) has(all, file, ".GuiWorldSelection", ".GuiCreateWorld", ".GuiWorldEdit", ".GuiYesNo");
			else has(all, file, ".SelectWorldScreen", ".CreateWorldScreen", ".EditWorldScreen", ".OptimizeWorldScreen", ".ConfirmScreen");
			if (file.endsWith("-mojang")) has(all, file, ".BackupConfirmScreen", ".DatapackLoadFailureScreen");
			if (file.endsWith("-yarn")) has(all, file, ".BackupPromptScreen", number(file) >= 1020003 ? ".DataPackFailureScreen" : ".DatapackFailureScreen");
			assertEquals(number(file) >= 1020003, all.contains(".RecoverWorldDataScreen") || all.contains(".RecoverWorldScreen"), file);
		}
	}

	@Test
	void everyVersionKnowsTheWayOntoAServer() throws Exception {
		for (String file : files()) {
			String all = file(file).get("client.join_screens");
			if (file.endsWith("-mcp")) has(all, file, ".GuiMultiplayer", ".GuiScreenServerList", ".GuiScreenAddServer", ".GuiScreenRealmsProxy");
			if (file.endsWith("-mojang")) {
				has(all, file, "com.mojang.realmsclient.", "net.minecraft.client.gui.screens.multiplayer.", ".DirectJoinServerScreen",
						number(file) >= 1021009 ? ".ManageServerScreen" : ".EditServerScreen");
				assertEquals(number(file) >= 26004000, all.contains("net.minecraft.client.gui.screens.friends."), file);
			}
			if (file.endsWith("-yarn")) {
				has(all, file, number(file) <= 1016001 ? "com.mojang.realmsclient." : "net.minecraft.client.realms.", "net.minecraft.client.gui.screen.multiplayer.");
				if (number(file) < 1020003) has(all, file, ".DirectConnectScreen", ".AddServerScreen"); // later they are in that package
			}
		}
		assertTrue(Names.load("26.4.1", "mojang").get("client.server_screens").contains("dialog.DialogScreen"));
	}

	/** On one of these the game counts as on a server, and then nothing can close the list of servers any more. */
	@Test
	void theListOfServersIsNoServer() throws Exception {
		for (String file : files()) {
			Names names = file(file);
			if (!names.has("client.server_screens")) continue;
			for (String screen : names.get("client.server_screens").split(",")) assertFalse(screen.endsWith(".") || screen.endsWith(".MultiplayerScreen"), file + ": " + screen);
		}
	}

	/** Forge calls the screens of 1.16 something else, and then none of the lists would fit. */
	@Test
	void aGameWithoutTheListedScreensIsNotChanged() {
		for (String key : new String[] {"client.join_screens", "client.server_screens", "client.world_screens", "client.world_questions", "screen.class"}) {
			Names names = NamesTest.changed(key, NamesTest.changed().get(key) + "Other");
			assertEquals("NOT_ON_THIS_VERSION", changing(new Game(names, client, 200)), key);
			Game game = new Game(names, client, true); // the author allows other worlds, not servers
			assertEquals("NOT_ON_THIS_VERSION", changing(game), key);
			assertEquals("done", game.act(() -> "done")); // to look, and to close a screen
			List<?> missing = (List<?>) game.status().get("not_available");
			assertEquals("change", ((Map<?, ?>) missing.get(0)).get("operation"));
			assertTrue(((Map<?, ?>) missing.get(0)).get("why").toString().contains("Other"), missing.toString());
		}
	}

	/** An entry with a dot at its end stands for the whole package. */
	@Test
	void aListCanNameAPackage() {
		client.screen = new net.minecraft.client.gui.screens.DirectJoinServerScreen();
		assertEquals("MULTIPLAYER_REFUSED", changing(with("client.join_screens", "net.minecraft.client.gui.screens.ConfirmScreen,net.minecraft.client.gui.screens.")));
		assertEquals("ok", changing(with("client.join_screens", "net.minecraft.client.gui.screens.ConfirmScreen,net.minecraft.client.gui.screen.")));
		assertEquals("NOT_ON_THIS_VERSION", changing(with("client.join_screens", "net.minecraft.client.gui.screens"))); // without the dot it's a class
	}

	@Test
	void everyVersionKnowsTheOpenWorld() {
		client.singleplayer = true;
		client.level = new ClientLevel();
		client.world = client.level;
		for (String version : new String[] {"1.12.2", "1.20.1", "1.20.4", "1.21.1", "26.4.1"}) {
			Names names = Names.load(version, version.equals("1.12.2") ? "mcp" : "mojang");
			assertTrue(names.has("client.world_screens"), version);
			client.worldFolder = "cake-minecraft-mcp";
			assertEquals("cake-minecraft-mcp", names.follow(client, "client.world_folder"), version);
		}
	}

	@Test
	void laterRunsAfterWhatIsAlreadyWaiting() {
		StringBuilder order = new StringBuilder();
		game.onMainThread(() -> {
			client.execute(() -> order.append("a"));
			game.later(() -> order.append("b"));
			return order.append("-");
		});
		game.onMainThread(() -> null);
		assertEquals("-ab", order.toString());
	}

	Game with(String key, String value) {
		return new Game(NamesTest.changed(key, value), client, 200);
	}

	@Test
	void aMissingNameSwitchesOffOnlyItsOperation() {
		client.screen = new Minecraft.TitleScreen();
		for (String value : new String[] {null, "gone()"}) {
			Game broken = with("client.stop", value);
			broken.needs("stop", () -> broken.names().check(Minecraft.class, "client.stop"));
			broken.needs("other", () -> { });
			assertEquals("title", broken.status().get("state"));
			List<?> missing = (List<?>) broken.status().get("not_available");
			assertEquals(1, missing.size());
			assertEquals("stop", ((Map<?, ?>) missing.get(0)).get("operation"));
			assertTrue(((Map<?, ?>) missing.get(0)).get("why").toString().contains("client.stop"), missing.toString());
			broken.require("other");
			BridgeError e = assertThrows(BridgeError.class, () -> broken.require("stop"));
			assertEquals("NOT_ON_THIS_VERSION", e.code());
			assertTrue(e.getMessage().contains("client.stop"), e.getMessage());
		}
	}

	@Test
	void nothingMissingIsAnEmptyList() {
		assertEquals(Collections.emptyList(), game.status().get("not_available"));
		assertFalse(game.onMainThread(game::statusNow).containsKey("not_available"));
	}

	@Test
	void aStatusThatNeedsAMissingNameIsUnknown() {
		assertEquals("unknown", with("client.screen", null).status().get("state"));
		assertNull(with("client.screen", null).status().get("screen"));
		assertNull(with("client.singleplayer", "gone()").status().get("singleplayer"));

		client.screen = new Minecraft.OptionsScreen(); // may be the menu of an open world
		assertEquals("unknown", with("client.level", "gone").status().get("state"));
		assertEquals("OptionsScreen", with("client.level", "gone").status().get("screen"));

		client.screen = new Minecraft.TitleScreen();
		assertEquals("title", with("client.level", "gone").status().get("state"));
		assertEquals("title", with("client.overlay", null).status().get("state")); // 1.12.2 has none
		assertEquals("unknown", with("client.overlay", "gone()").status().get("state")); // may still be loading

		client.level = new ClientLevel();
		assertEquals("in_world", with("client.screen", null).status().get("state"));
	}

	@Test
	void frozenGameIsReported() {
		CountDownLatch thaw = new CountDownLatch(1);
		client.execute(() -> {
			try {
				thaw.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		});
		assertEquals("GAME_NOT_RESPONDING", assertThrows(BridgeError.class, game::status).code());
		thaw.countDown();
	}

	/** Holds the main thread, and then forgets everything that came meanwhile. */
	void forgetAfter(long ms) {
		client.execute(() -> {
			try {
				Thread.sleep(ms);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			client.dropAllTasks();
		});
	}

	@Test
	void aQuestionIsAskedAgainIfTheGameForgetsIt() {
		int[] ran = {0};
		forgetAfter(20);
		assertEquals("answer", game.onMainThread(() -> {
			ran[0]++;
			return "answer";
		}));
		forgetAfter(20);
		assertEquals("starting", game.status().get("state"));
		game.onMainThread(() -> null);
		assertEquals(1, ran[0]);
	}

	/** By then the game may show something else, and a click would hit that. */
	@Test
	void anActionIsNotRepeatedIfTheGameForgetsIt() {
		boolean[] ran = {false};
		forgetAfter(20);
		assertEquals("GAME_NOT_RESPONDING", assertThrows(BridgeError.class, () -> game.act(() -> ran[0] = true)).code());
		game.onMainThread(() -> null);
		assertFalse(ran[0]);
	}

	@Test
	void workThatHasBegunIsReportedAsSuch() {
		CountDownLatch thaw = new CountDownLatch(1);
		BridgeError e = assertThrows(BridgeError.class, () -> game.act(() -> {
			thaw.await();
			return null;
		}));
		thaw.countDown();
		assertEquals("GAME_NOT_RESPONDING", e.code());
		assertTrue(e.getMessage().contains("began"), e.getMessage());
	}

	@Test
	void aClassBrokenByAModSwitchesOffOnlyItsOperation() {
		client.screen = new Minecraft.TitleScreen();
		Game broken = with("slot.class", "broken.Broken");
		broken.needs("screen", () -> broken.type("slot.class"));
		broken.needs("command", () -> {
			throw new RuntimeException("Mixin transformation failed", new IllegalStateException("somemod.mixins.json:SlotMixin"));
		});
		Map<String, Object> status = broken.status();
		assertEquals("title", status.get("state"));
		String missing = status.get("not_available").toString();
		assertTrue(missing.contains("broken.Broken") && missing.contains("ClassFormatError"), missing);
		assertTrue(missing.contains("somemod.mixins.json:SlotMixin"), missing);
	}

	@Test
	void aServerThatSetsItsClientUpAgainIsStillAServer() {
		client.screen = new ServerReconfigScreen();
		assertEquals(true, game.status().get("multiplayer"));
		client.singleplayer = true;
		assertEquals(false, game.status().get("multiplayer"));
	}

	@Test
	void lateWorkIsDropped() throws Exception {
		CountDownLatch thaw = new CountDownLatch(1);
		client.execute(() -> {
			try {
				thaw.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		});
		boolean[] ran = {false};
		assertThrows(BridgeError.class, () -> game.onMainThread(() -> ran[0] = true));
		thaw.countDown();
		game.onMainThread(() -> null);
		assertEquals(false, ran[0]); // the caller was told it failed, so it must not happen later
	}

	/** The caller was told that the game stops, so a main thread that is busy for a while must not lose it. */
	@Test
	void aBusyGameStillStops() throws Exception {
		CountDownLatch thaw = new CountDownLatch(1);
		client.execute(() -> {
			try {
				thaw.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		});
		Thread caller = new Thread(() -> {
			try {
				game.stop();
			} catch (BridgeError e) {
				// the limit of 200 ms
			}
		});
		caller.start();
		caller.join();
		Thread.sleep(300);
		thaw.countDown();
		main.join(5000);
		assertFalse(main.isAlive());
	}

	@Test
	void errorsComeBack() {
		assertEquals("X", assertThrows(BridgeError.class, () -> game.onMainThread(() -> {
			throw new BridgeError("X", "x");
		})).code());
	}
}

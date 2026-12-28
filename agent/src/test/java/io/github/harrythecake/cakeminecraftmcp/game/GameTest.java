package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import net.minecraft.client.Minecraft;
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
		client.level = new Object();
		assertEquals("starting", game.status().get("state"));
	}

	@Test
	void levelMeansInWorld() {
		client.level = new Object();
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

		client.level = new Object();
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

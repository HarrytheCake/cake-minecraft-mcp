package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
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

	@Test
	void errorsComeBack() {
		assertEquals("X", assertThrows(BridgeError.class, () -> game.onMainThread(() -> {
			throw new BridgeError("X", "x");
		})).code());
	}
}

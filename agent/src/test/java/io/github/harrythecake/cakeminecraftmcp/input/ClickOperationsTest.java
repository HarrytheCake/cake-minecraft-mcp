package io.github.harrythecake.cakeminecraftmcp.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import io.github.harrythecake.cakeminecraftmcp.game.Game;
import io.github.harrythecake.cakeminecraftmcp.game.Names;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ClickOperationsTest {
	static final class FakeClicker extends Clicker {
		int[] size = {854, 480};
		boolean read = true;
		boolean crash;
		boolean canCancel = true;
		int clicks;
		int cancelled;

		@Override
		public int[] windowSize() {
			return size;
		}

		@Override
		public void click(double x, double y, int button) {
			clicks++;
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

	@BeforeEach
	void start() {
		main = new Thread(() -> {
			try {
				client.run();
			} catch (InterruptedException e) {
				// test is over
			}
		}, "main");
		main.setDaemon(true);
		main.start();
		new ClickOperations(new Game(Names.load("1.20.4", "mojang"), client), clicker, 100).addTo(operations);
		corner.put("x", 1.0);
		corner.put("y", 1.0);
	}

	@AfterEach
	void end() {
		main.interrupt();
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
}

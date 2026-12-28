package io.github.harrythecake.mcdevbridge.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.harrythecake.mcdevbridge.core.BridgeError;
import io.github.harrythecake.mcdevbridge.core.BridgeServer.Operation;
import io.github.harrythecake.mcdevbridge.game.Game;
import io.github.harrythecake.mcdevbridge.game.Names;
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
		int clicks;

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
			return !read;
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
		assertEquals("CLICK_NOT_READ", assertThrows(BridgeError.class, () -> operations.get("click").run(corner)).code());
	}
}

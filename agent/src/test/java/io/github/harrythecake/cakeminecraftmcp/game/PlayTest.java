package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import io.github.harrythecake.cakeminecraftmcp.core.Json;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PlayTest {
	/** Reads a click at the next question, like SDL and LWJGL 2, or at once, like GLFW. */
	final class FakeMouse implements Play.Input {
		final List<String> clicks = new ArrayList<>();
		final List<Double> moments = new ArrayList<>();
		boolean late;
		boolean never;
		int waiting;
		int held;
		int cancelled;
		/** What a click does, later as in the game, because that is running a task already. */
		Runnable effect;

		@Override
		public boolean pending() {
			return waiting > 0 && (never || --waiting > 0);
		}

		@Override
		public void click(double x, double y, int button, int modifiers) {
			if (waiting > 0) throw new IllegalStateException("the last one isn't read yet");
			if (held != 0) throw new IllegalStateException("shift is still down");
			clicks.add((int) x + " " + (int) y + " " + button + " " + modifiers);
			moments.add(System.currentTimeMillis() / 1000.0);
			held = modifiers;
			if (late || never) waiting = 2;
			if (effect != null) client.execute(effect);
		}

		@Override
		public void type(String text) {
			click(0, 0, 0, 0);
			clicks.set(clicks.size() - 1, "type " + text);
		}

		@Override
		public void enter() {
			click(0, 0, 0, 0);
			clicks.set(clicks.size() - 1, "enter");
		}

		@Override
		public void release() {
			held = 0;
		}

		@Override
		public boolean cancel() {
			cancelled++;
			waiting = 0;
			return true;
		}
	}

	final Minecraft client = new Minecraft();
	final FakeMouse mouse = new FakeMouse();
	final Map<String, Operation> operations = new HashMap<>();
	Game game;
	Thread main;

	@BeforeEach
	void start() {
		client.level = new ClientLevel();
		for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) client.level.blocks.put(new BlockPos(x, 63, z), "minecraft:stone");
		client.player = new LocalPlayer();
		client.singleplayer = true;
		client.ticking = true;
		main = client.start();
		game = new Game(Names.load("1.20.4", "mojang"), client, 1000);
		new Play(game, new Screens(game, 0), mouse, 1500).addTo(operations);
	}

	@AfterEach
	void end() {
		main.interrupt();
	}

	Map<?, ?> play(String steps) throws Exception {
		return (Map<?, ?>) operations.get("play").run(Collections.singletonMap("steps", Json.parse(steps)));
	}

	void nothingIsLeft() {
		game.onMainThread(() -> null);
		game.onMainThread(() -> null);
		for (KeyMapping key : client.options.keyMappings) if (key != null) assertFalse(key.consumeClick(), key.getName());
		assertEquals(0, mouse.held);
	}

	/** Each press must hit what its own turn looks at, so two entries never share a tick. */
	@Test
	void turnsAndPressesOnceATick() throws Exception {
		StringBuilder steps = new StringBuilder();
		for (int i = 0; i < 20; i++) steps.append(i == 0 ? "[" : ",").append("{\"look\":[").append(i * 18 - 180).append(",60],\"keys\":[\"key.use\"]}");
		long begin = client.level.time;
		Map<?, ?> result = play(steps + "]");
		assertEquals(20, result.get("played"));
		assertEquals("{}", result.get("failed").toString());
		assertEquals(20, client.used.size(), client.used.toString());
		assertTrue(client.used.stream().map(line -> line.split(" @")[0]).distinct().count() > 5, client.used.toString());
		assertTrue(client.level.time - begin < 60, "about one entry a tick, not " + (client.level.time - begin) + " ticks for 20");
		assertEquals("in_world", ((Map<?, ?>) result.get("after")).get("state"));
		nothingIsLeft();
	}

	/** Otherwise the first press would hit what the second turn looks at. */
	@Test
	void waitsUntilASlowGameHasReadItsKeys() throws Exception {
		client.ticking = false;
		client.ignoresKeys = true;
		Thread slow = new Thread(() -> {
			try {
				Thread.sleep(300);
			} catch (InterruptedException e) {
				return;
			}
			client.ignoresKeys = false;
		});
		slow.start();
		play("[{\"look\":[0,60],\"keys\":[\"key.use\"]},{\"look\":[90,60],\"keys\":[\"key.use\"]}]");
		assertEquals(2, client.used.stream().map(line -> line.split(" @")[0]).distinct().count(), client.used.toString());
	}

	@Test
	void clicksSeveralTimesInOneEntry() throws Exception {
		client.ticking = false; // a paused game has no ticks
		game.onMainThread(() -> {
			client.setScreen(new InventoryScreen(client.player));
			return null;
		});
		String clicks = "[{\"clicks\":[{\"x\":1,\"y\":2},{\"x\":3,\"y\":4,\"button\":1,\"shift\":true},{\"x\":5,\"y\":6}]},{\"clicks\":[{\"x\":7,\"y\":8}]}]";
		List<String> all = java.util.Arrays.asList("1 2 0 0", "3 4 1 1", "5 6 0 0", "7 8 0 0");
		assertEquals(4, play(clicks).get("clicks"));
		assertEquals(all, mouse.clicks);
		nothingIsLeft();
		mouse.clicks.clear();
		mouse.late = true;
		play(clicks);
		assertEquals(all, mouse.clicks);
		nothingIsLeft();
	}

	/** The first click opens the way onto a server. Nothing else of the same entry may land there. */
	@Test
	void looksAtTheScreenAgainBeforeEachClick() {
		game.onMainThread(() -> {
			client.setScreen(new InventoryScreen(client.player));
			return null;
		});
		mouse.effect = () -> client.setScreen(new DirectJoinServerScreen());
		String steps = "[{\"clicks\":[{\"x\":1,\"y\":1},{\"x\":2,\"y\":2}],\"text\":\"example.com\",\"enter\":true}]";
		BridgeError e = assertThrows(BridgeError.class, () -> play(steps));
		assertEquals("MULTIPLAYER_REFUSED", e.code());
		assertEquals(Collections.singletonList("1 1 0 0"), mouse.clicks);
	}

	/** One entry a tick: many of them need more than the time that is kept for a slow game. */
	@Test
	void manyEntriesGetTheTimeTheyNeed() throws Exception {
		String many = String.join(",", Collections.nCopies(300, "{\"look\":[0,0]}"));
		long begin = System.nanoTime();
		Map<?, ?> result = play("[" + many + "]");
		assertTrue(System.nanoTime() - begin > 1_600_000_000L, "too fast to show anything");
		assertEquals(300, result.get("played"), result.toString());
	}

	@Test
	void endsAtOnceWhenNobodyWaitsForItAnyMore() throws Exception {
		Thread other = new Thread(() -> {
			try {
				Thread.sleep(300);
				operations.get("end_play").run(Collections.emptyMap());
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
		other.start();
		long begin = System.nanoTime();
		Map<?, ?> result = play(System.currentTimeMillis() / 1000.0, "[{\"look\":[0,0]},{\"at\":5,\"keys\":[\"key.use\"]}]");
		assertTrue(System.nanoTime() - begin < 1_500_000_000L, result.toString());
		assertEquals(1, result.get("played"));
		assertTrue(result.get("why").toString().contains("1 of 2"), result.toString());
		assertEquals(1, play("[{\"look\":[0,0]}]").get("played")); // the next one plays again
		nothingIsLeft();
	}

	Map<?, ?> play(double start, String steps) throws Exception {
		Map<String, Object> args = new HashMap<>();
		args.put("start_time", start);
		args.put("steps", Json.parse(steps));
		return (Map<?, ?>) operations.get("play").run(args);
	}

	/** Several games can play together like this: each entry has its moment, whatever tick it is. */
	@Test
	void playsEachEntryAtItsMoment() throws Exception {
		client.ticking = false; // without moments, each would take 100 ms
		game.onMainThread(() -> {
			client.setScreen(new InventoryScreen(client.player));
			return null;
		});
		double start = System.currentTimeMillis() / 1000.0 + 0.4;
		double[] at = {0, 0.05, 0.1, 0.6, 1.7}; // the last one is later than the limit of 1.5 s, which counts from there
		StringBuilder steps = new StringBuilder();
		for (double one : at) steps.append(steps.length() == 0 ? "[" : ",").append("{\"at\":").append(one).append(",\"clicks\":[{\"x\":1,\"y\":1}]}");
		Map<?, ?> result = play(start, steps + "]");
		assertEquals(5, result.get("played"), result.toString());
		for (int i = 0; i < at.length; i++) {
			double off = mouse.moments.get(i) - start - at[i];
			assertTrue(off > -0.02 && off < 0.08, i + " was " + off + " s off");
		}
		assertTrue(((Number) result.get("latest_ms")).longValue() < 80, result.toString());
		assertFalse(play("[{\"look\":[0,0]}]").containsKey("latest_ms"));
	}

	@Test
	void saysHowLateItWas() throws Exception {
		Map<?, ?> result = play(System.currentTimeMillis() / 1000.0 - 2, "[{\"at\":1,\"look\":[0,0]},{\"look\":[1,0]},{\"at\":1.5,\"look\":[2,0]}]");
		assertEquals(3, result.get("played"));
		long late = ((Number) result.get("latest_ms")).longValue();
		assertTrue(late > 950 && late < 1300, result.toString());
	}

	@Test
	void refusesMomentsThatCannotBe() {
		double now = System.currentTimeMillis() / 1000.0;
		for (String wrong : new String[] {"[{\"at\":-1,\"look\":[0,0]}]", "[{\"at\":\"1\",\"look\":[0,0]}]", "[{\"at\":2,\"look\":[0,0]},{\"at\":1,\"look\":[0,0]}]", "[{\"at\":100,\"look\":[0,0]}]", "[{\"at\":1}]"}) {
			assertEquals("BAD_REQUEST", assertThrows(BridgeError.class, () -> play(now, wrong), wrong).code(), wrong);
		}
		assertTrue(assertThrows(BridgeError.class, () -> play("[{\"at\":1,\"look\":[0,0]}]")).getMessage().contains("start_time"));
		assertEquals("BAD_REQUEST", assertThrows(BridgeError.class, () -> play(-1e12, "[{\"at\":1,\"look\":[0,0]}]")).code());
		assertTrue(assertThrows(BridgeError.class, () -> play(now + 3600, "[{\"at\":1,\"look\":[0,0]}]")).getMessage().contains("90"));
	}

	@Test
	void typesIntoTheScreenAKeyOpened() throws Exception {
		for (boolean late : new boolean[] {false, true}) {
			mouse.late = late;
			mouse.clicks.clear();
			assertEquals("{NO_SCREEN=2}", play("[{\"text\":\"a\",\"enter\":true},{\"keys\":[\"key.inventory\"],\"text\":\" Größe\"},{\"text\":\"b\",\"enter\":true}]").get("failed").toString());
			assertEquals(java.util.Arrays.asList("type  Größe", "type b", "enter"), mouse.clicks);
			game.onMainThread(() -> {
				client.setScreen(null);
				return null;
			});
		}
	}

	@Test
	void whatCannotBeDoneIsCountedAndTheRestGoesOn() throws Exception {
		Map<?, ?> result = play("[{\"keys\":[\"key.nothing\"]},{\"clicks\":[{\"target\":\"1.1\"},{\"x\":1,\"y\":1}]},{\"keys\":[\"key.inventory\"]},{\"keys\":[\"key.use\"]},{\"keys\":[\"key.use\"]}]");
		assertEquals(5, result.get("played"));
		assertEquals("{NO_SUCH_KEY=1, SCREEN_CHANGED=1, NO_SCREEN=1, SCREEN_OPEN=2}", result.get("failed").toString());
		assertTrue(result.get("first_problem").toString().contains("key.nothing") || result.get("first_problem").toString().contains("key mapping"));
		assertTrue(client.used.isEmpty());
		nothingIsLeft();
	}

	@Test
	void nothingHappensAfterItsEnd() throws Exception {
		client.ignoresKeys = true;
		play("[{\"keys\":[\"key.use\"]}]");
		client.ignoresKeys = false;
		nothingIsLeft();
		assertTrue(client.used.isEmpty());
		game.onMainThread(() -> {
			client.setScreen(new InventoryScreen(client.player));
			return null;
		});
		mouse.never = true;
		Map<?, ?> result = play("[{\"clicks\":[{\"x\":1,\"y\":1,\"shift\":true}]},{\"clicks\":[{\"x\":1,\"y\":1}]}]");
		assertEquals(0, result.get("played")); // the game never read its click
		assertTrue(result.get("why").toString().contains("0 of 2"), result.toString());
		assertEquals(1, mouse.cancelled);
		nothingIsLeft();
	}

	@Test
	void refusesOtherWorldsAndNonsense() throws Exception {
		for (String wrong : new String[] {"[]", "{}", "[1]", "[{}]", "[{\"look\":[1]}]", "[{\"look\":[1,91]}]", "[{\"keys\":[1]}]", "[{\"keys\":\"key.use\"}]",
				"[{\"clicks\":[{}]}]", "[{\"clicks\":[{\"x\":1}]}]", "[{\"clicks\":[{\"x\":1,\"y\":1,\"button\":3}]}]", "[{\"klicks\":[]}]", "[{\"text\":\"\"}]", "[{\"text\":\"a\\nb\"}]", "[{\"enter\":false}]"}) {
			assertEquals("BAD_REQUEST", assertThrows(BridgeError.class, () -> play(wrong), wrong).code(), wrong);
		}
		String many = String.join(",", Collections.nCopies(501, "{\"look\":[0,0]}"));
		assertEquals("BAD_REQUEST", assertThrows(BridgeError.class, () -> play("[" + many + "]")).code());
		client.singleplayer = false;
		assertEquals("MULTIPLAYER_REFUSED", assertThrows(BridgeError.class, () -> play("[{\"look\":[0,0]}]")).code());
		assertEquals(90, client.player.getYRot());
	}
}

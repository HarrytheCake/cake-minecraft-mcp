package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The player stands at 0 64 0 and looks west. */
class UseTest {
	static final List<Double> CHEST = Arrays.asList(0.0, 65.0, 3.0);

	final Minecraft client = new Minecraft();
	final Map<String, Operation> operations = new HashMap<>();
	Game game;
	Thread main;

	@BeforeEach
	void start() {
		client.level = new ClientLevel();
		client.level.blocks.put(new BlockPos(0, 65, 3), "minecraft:chest");
		client.player = new LocalPlayer();
		client.singleplayer = true;
		client.ticking = true;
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
	}

	Map<?, ?> run(Object... pairs) throws Exception {
		Map<String, Object> args = new HashMap<>();
		for (int i = 0; i < pairs.length; i += 2) args.put((String) pairs[i], pairs[i + 1]);
		return (Map<?, ?>) operations.get("use").run(args);
	}

	BridgeError error(Object... pairs) {
		return assertThrows(BridgeError.class, () -> run(pairs), Arrays.toString(pairs));
	}

	String code(Object... pairs) {
		return error(pairs).code();
	}

	static Map<?, ?> at(Map<?, ?> result) {
		return (Map<?, ?>) result.get("looking_at");
	}

	void nothingIsLeft() {
		game.onMainThread(() -> null);
		game.onMainThread(() -> null);
		for (KeyMapping key : client.options.keyMappings) {
			if (key == null) continue;
			assertFalse(key.isDown(), key.getName());
			assertFalse(key.consumeClick(), key.getName());
		}
	}

	@Test
	void turnsToTheBlockAndUsesIt() throws Exception {
		Map<?, ?> result = run("block", CHEST);
		assertEquals("{type=block, block=[0, 65, 3], side=north, is=Block{minecraft:chest}}", at(result).toString());
		assertEquals("in_world", ((Map<?, ?>) result.get("before")).get("state"));
		assertEquals("in_world", ((Map<?, ?>) result.get("after")).get("state"));
		assertEquals(0L, ((Number) result.get("held_ticks")).longValue());
		assertEquals(1, client.used.size());
		assertTrue(client.used.get(0).startsWith("BlockPos{x=0, y=65, z=3} north @"), client.used.toString());
		assertEquals(0, client.player.getYRot(), 0.01);
		nothingIsLeft();
	}

	/** The server learns only once a tick where the player looks, and a furnace faces that way. */
	@Test
	void theServerKnowsTheNewDirectionFirst() throws Exception {
		run("block", CHEST);
		String line = client.used.get(0);
		assertTrue(Integer.parseInt(line.substring(line.indexOf('@') + 1)) >= 2, line);
	}

	@Test
	void aSideCanBeChosen() throws Exception {
		client.level.blocks.clear();
		client.level.blocks.put(new BlockPos(0, 64, 2), "minecraft:stone");
		assertEquals("up", at(run("block", Arrays.asList(0.0, 64.0, 2.0), "side", "up")).get("side"));
		assertEquals("north", at(run("block", Arrays.asList(0.0, 64.0, 2.0), "side", "north")).get("side"));
		float yaw = client.player.getYRot();
		float pitch = client.player.getXRot();
		BridgeError e = error("block", Arrays.asList(0.0, 64.0, 2.0), "side", "south");
		assertEquals("NOT_IN_SIGHT", e.code());
		assertTrue(e.getMessage().contains("side=up") || e.getMessage().contains("side=north"), e.getMessage());
		assertEquals(yaw, client.player.getYRot());
		assertEquals(pitch, client.player.getXRot());
		assertEquals(2, client.used.size());
	}

	/** Its middle is hidden, but a part of it can be seen, as with a block behind a fence or a flat one. */
	@Test
	void aBlockIsFoundByAnyOfItsParts() throws Exception {
		client.level.blocks.put(new BlockPos(0, 65, 2), "minecraft:glass");
		client.level.blocks.put(new BlockPos(1, 65, 3), "minecraft:lever");
		assertEquals("[1, 65, 3]", at(run("block", Arrays.asList(1.0, 65.0, 3.0))).get("block").toString());
	}

	@Test
	void nothingIsPressedWhenTheBlockIsNotInSight() {
		client.level.blocks.put(new BlockPos(0, 65, 1), "minecraft:stone");
		client.level.blocks.put(new BlockPos(0, 66, 1), "minecraft:stone");
		BridgeError hidden = error("block", CHEST);
		assertEquals("NOT_IN_SIGHT", hidden.code());
		assertTrue(hidden.getMessage().contains("Block{minecraft:stone}"), hidden.getMessage());
		BridgeError far = error("block", Arrays.asList(0.0, 65.0, 9.0));
		assertEquals("NOT_IN_SIGHT", far.code());
		client.level.blocks.clear();
		assertTrue(error("block", CHEST).getMessage().contains("nothing"));
		client.entityInSight = new Entity("entity.minecraft.cow", "Bessie");
		assertTrue(error("block", CHEST).getMessage().contains("entity.minecraft.cow"));
		assertEquals(90, client.player.getYRot());
		assertTrue(client.used.isEmpty());
		nothingIsLeft();
	}

	@Test
	void withoutABlockItUsesWhatThePlayerLooksAt() throws Exception {
		assertEquals("{type=nothing}", at(run()).toString());
		assertEquals(90, client.player.getYRot());
		client.entityInSight = new Entity("entity.minecraft.cow", "Bessie");
		assertEquals("{type=entity, is=entity.minecraft.cow, name=Bessie}", at(run("key", "key.use")).toString());
		assertEquals(2, client.used.size());
	}

	@Test
	void sneaksFirst() throws Exception {
		run("block", CHEST, "sneak", true);
		assertTrue(client.used.get(0).contains(" sneaking @"), client.used.toString());
		nothingIsLeft();
	}

	/** Much can happen in the two ticks before the press. */
	@Test
	void letsGoWhenTheBlockIsGoneBeforeThePress() throws Exception {
		Thread vanish = new Thread(() -> {
			while (!client.options.keyShift.isDown()) Thread.yield();
			client.execute(() -> client.level.blocks.clear());
		});
		vanish.start();
		assertEquals("NOT_IN_SIGHT", code("block", CHEST, "sneak", true));
		vanish.join();
		assertTrue(client.used.isEmpty());
		nothingIsLeft();
	}

	@Test
	void holdsTheKey() throws Exception {
		Map<?, ?> result = run("hold_ticks", 20.0);
		long held = ((Number) result.get("held_ticks")).longValue();
		assertTrue(held >= 20 && held <= 25, result.toString());
		assertTrue(client.useDown >= 19 && client.useDown <= 26, "" + client.useDown);
		assertEquals(1, client.used.size());
		nothingIsLeft();
	}

	/** Walking and jumping ask only whether the key is down. */
	@Test
	void aHeldKeyMayIgnoreThePress() throws Exception {
		assertEquals(false, run("key", "key.jump", "hold_ticks", 5.0).get("press_read"));
		assertEquals(true, run("hold_ticks", 5.0).get("press_read"));
		nothingIsLeft();
	}

	@Test
	void aPressNobodyReadsIsTakenBack() {
		assertEquals("KEY_NOT_READ", code("key", "key.jump", "sneak", true));
		nothingIsLeft();
	}

	@Test
	void aScreenEndsTheHolding() throws Exception {
		client.opens = new Minecraft.OptionsScreen();
		Map<?, ?> result = run("block", CHEST, "hold_ticks", 200.0, "sneak", true);
		assertEquals("OptionsScreen", ((Map<?, ?>) result.get("after")).get("screen"));
		assertTrue(((Number) result.get("held_ticks")).longValue() < 50, result.toString());
		assertEquals(true, result.get("press_read"));
		nothingIsLeft();
	}

	@Test
	void letsGoWhenTheWorldIsLeft() throws Exception {
		Thread leave = new Thread(() -> {
			try {
				Thread.sleep(150);
				client.execute(() -> {
					client.level = null;
					client.dropAllTasks();
				});
			} catch (InterruptedException e) {
				// test is over
			}
		});
		leave.start();
		assertNull(((Map<?, ?>) run("hold_ticks", 200.0).get("after")).get("tick"));
		nothingIsLeft();
	}

	/** A world whose time stands still, for example with /tick freeze. */
	@Test
	void aFrozenWorldDoesNotHoldForever() throws Exception {
		client.ticking = false;
		long start = System.nanoTime();
		run("block", CHEST, "hold_ticks", 10.0);
		assertTrue(System.nanoTime() - start < 6_000_000_000L);
		nothingIsLeft();
	}

	@Test
	void refusesWhereKeysDoNothing() {
		client.execute(() -> client.setScreen(new Minecraft.OptionsScreen()));
		assertEquals("SCREEN_OPEN", code());
		client.execute(() -> client.setScreen(null));
		client.overlay = new Object();
		assertEquals("GAME_LOADING", code());
		client.overlay = null;
		BridgeError e = error("key", "key.usee");
		assertEquals("NO_SUCH_KEY", e.code());
		assertTrue(e.getMessage().contains("key.use"), e.getMessage());
		client.worldFolder = "My World";
		assertEquals("OTHER_WORLD", code());
		client.singleplayer = false;
		assertEquals("MULTIPLAYER_REFUSED", code());
		client.level = null;
		assertEquals("NOT_IN_WORLD", code());
		assertTrue(client.used.isEmpty());
	}

	@Test
	void refusesArgumentsThatMakeNoSense() {
		for (Object[] wrong : new Object[][] {{"key", 1.0}, {"block", "0 65 3"}, {"block", Arrays.asList(0.0, 65.0)}, {"block", Arrays.asList(0.5, 65.0, 3.0)},
				{"block", Arrays.asList(0.0, 65.0, 1e9)}, {"side", "up"}, {"block", CHEST, "side", "left"}, {"sneak", 1.0}, {"hold_ticks", -1.0},
				{"hold_ticks", 201.0}, {"hold_ticks", 1.5}, {"key", "key.attack", "hold_ticks", 5.0}}) {
			assertEquals("BAD_REQUEST", code(wrong), Arrays.toString(wrong));
		}
		assertTrue(client.used.isEmpty());
	}

	@Test
	void aVersionWithoutTheNamesSaysSo() {
		use(new Game(Names.load("1.20.1", "mojang"), client));
		assertEquals("NOT_ON_THIS_VERSION", code());
	}
}

package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import example.mod.Machine;
import example.mod2.Other;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.BridgeServer.Operation;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CallTest {
	static final String MACHINE = "example.mod.Machine";
	static final List<Object> AT = Arrays.asList(1.0, 64.0, 2.0);

	final Minecraft client = new Minecraft();
	final Map<String, Operation> operations = new HashMap<>();
	Game game;
	Thread main;

	@BeforeEach
	void start() {
		client.level = new ClientLevel();
		client.player = new LocalPlayer();
		client.singleplayer = true;
		main = client.start();
		allow("example.mod");
	}

	void allow(String... beginnings) {
		game = new Game(Names.load("1.20.4", "mojang"), client, 1000);
		new Call(game, Arrays.asList(beginnings), 500).addTo(operations);
	}

	@AfterEach
	void end() {
		main.interrupt();
	}

	Map<?, ?> run(Object... pairs) throws Exception {
		Map<String, Object> args = new HashMap<>();
		for (int i = 0; i < pairs.length; i += 2) args.put((String) pairs[i], pairs[i + 1]);
		return (Map<?, ?>) operations.get("call").run(args);
	}

	Object value(Object... pairs) throws Exception {
		return run(pairs).get("value");
	}

	/** A static method of the machine. */
	Object call(String method, Object... args) throws Exception {
		return value("class", MACHINE, "method", method, "args", Arrays.asList(args));
	}

	BridgeError error(Object... pairs) {
		return assertThrows(BridgeError.class, () -> run(pairs), Arrays.toString(pairs));
	}

	String code(Object... pairs) {
		return error(pairs).code();
	}

	String code(String method, List<?> args) {
		return code("class", MACHINE, "method", method, "args", args);
	}

	static Map<String, Object> on(String how, Object value) {
		return Collections.singletonMap(how, value);
	}

	@Test
	void callsAStaticMethodOnTheChosenThread() throws Exception {
		assertEquals("{value=Hello Bob @Server thread, type=java.lang.String}",
				run("class", MACHINE, "method", "hello", "args", Collections.singletonList("Bob")).toString());
		assertEquals("Hello Bob @main", value("class", MACHINE, "method", "hello", "args", Collections.singletonList("Bob"), "thread", "client"));
		assertEquals("{value=null, type=null}", run("class", MACHINE, "method", "nothing").toString());
	}

	@Test
	void readsAField() throws Exception {
		assertEquals("{value=7, type=java.lang.Integer}", run("class", MACHINE, "field", "COUNT").toString());
		assertEquals(1.5, value("class", MACHINE, "field", "heat", "on", on("field", "INSTANCE")));
		assertEquals("a title", value("class", MACHINE, "method", "title", "on", on("field", "INSTANCE")));
	}

	@Test
	void callsAnObjectInAStaticField() throws Exception {
		Object before = value("class", MACHINE, "field", "energy", "on", on("field", "INSTANCE"));
		assertEquals((Integer) before + 5, value("class", MACHINE, "method", "add", "args", Collections.singletonList(5.0), "on", on("field", "INSTANCE")));
		assertEquals("NO_OBJECT", code("class", MACHINE, "method", "add", "args", Collections.singletonList(5.0), "on", on("field", "NOTHING")));
		assertEquals("NO_OBJECT", code("class", MACHINE, "method", "add", "args", Collections.singletonList(5.0)));
		assertEquals("NO_OBJECT", code("class", MACHINE, "field", "energy"));
	}

	@Test
	void callsABlockEntityOfThatThread() throws Exception {
		Machine shown = new Machine();
		Machine real = new Machine();
		client.level.blockEntities.put(new BlockPos(1, 64, 2), shown);
		client.getSingleplayerServer().level.blockEntities.put(new BlockPos(1, 64, 2), real);
		assertEquals(42, value("method", "add", "args", Collections.singletonList(2.0), "on", on("block_entity", AT)));
		assertEquals("Machine with 42", real.toString());
		assertEquals("Machine with 40", shown.toString());
		assertEquals(40, value("field", "energy", "on", on("block_entity", AT), "thread", "client"));
		assertNull(value("class", MACHINE, "method", "load", "on", on("block_entity", AT))); // the mod's own version of the game's method
		assertEquals("Machine with 0", real.toString());
		assertEquals("NO_BLOCK_ENTITY", code("field", "energy", "on", on("block_entity", Arrays.asList(1.0, 65.0, 2.0))));
		BridgeError other = error("class", "example.mod.Colour", "field", "energy", "on", on("block_entity", AT));
		assertEquals("NO_OBJECT", other.code());
		assertTrue(other.getMessage().contains(MACHINE), other.getMessage());
	}

	@Test
	void withoutAListNothingIsAllowed() {
		allow();
		assertEquals("CALLS_NOT_ALLOWED", code("class", MACHINE, "method", "nothing"));
		assertEquals("CALLS_NOT_ALLOWED", code("field", "energy", "on", on("block_entity", AT)));
	}

	@Test
	void onlyWhatTheAuthorAllowed() throws Exception {
		client.getSingleplayerServer().level.blockEntities.put(new BlockPos(1, 64, 2), new Machine());
		int touched = Other.touched();
		String[][] refused = {{"example.mod2.Other", "touch"}, {"example.mod.Child", "touch"}, {"java.lang.Runtime", "getRuntime"}, {"java.lang.System", "gc"},
				{"net.minecraft.client.Minecraft", "getInstance"}, {"example.modX", "a"}, {"example", "a"}, {"[Lexample.mod.Machine;", "clone"}};
		for (String[] one : refused) assertEquals("CALLS_NOT_ALLOWED", code("class", one[0], "method", one[1]), one[0]);
		// inherited from the game or Java
		BridgeError inherited = error("method", "setRemoved", "on", on("block_entity", AT));
		assertEquals("CALLS_NOT_ALLOWED", inherited.code());
		assertTrue(inherited.getMessage().contains("net.minecraft.world.level.block.entity.BlockEntity"), inherited.getMessage());
		assertEquals("CALLS_NOT_ALLOWED", code("method", "getClass", "on", on("block_entity", AT)));
		assertEquals("CALLS_NOT_ALLOWED", code("field", "worldPosition", "on", on("block_entity", AT)));
		// the object comes from a class that isn't allowed
		assertEquals("CALLS_NOT_ALLOWED", code("class", "example.mod.Child", "field", "energy", "on", on("field", "MACHINE")));
		assertEquals("CALLS_NOT_ALLOWED", code("class", "example.mod.Child", "field", "touched"));
		assertEquals(touched, Other.touched());
		assertEquals("own", value("class", "example.mod.Child", "field", "OWN"));

		allow(MACHINE); // one class, with those inside it
		assertEquals("Hello Bob @Server thread", call("hello", "Bob"));
		assertEquals(7, value("class", MACHINE + "$Part", "method", "size"));
		assertEquals("CALLS_NOT_ALLOWED", code("class", "example.mod.Child", "field", "OWN"));
		allow("example.mod2.");
		assertEquals(Other.touched() + 1, value("class", "example.mod2.Other", "method", "touch"));
	}

	/** The method of an allowed class can lead to code of one that isn't, through the compiler's own second method. */
	@Test
	void aMethodThatAnotherClassOverridesBelongsToThatClass() throws Exception {
		int touched = Other.touched();
		for (String method : new String[] {"handle", "handle(java.lang.Object)", "handle(java.lang.String)"}) {
			String code = code("class", "example.mod.Handler", "method", method, "args", Collections.singletonList("a"), "on", on("field", "OF_ANOTHER_MOD"));
			assertTrue(code.equals("CALLS_NOT_ALLOWED") || code.equals("NO_SUCH_METHOD"), method + ": " + code);
		}
		assertEquals(touched, Other.touched());
		assertEquals("own a", value("class", "example.mod.Handler", "method", "handle", "args", Collections.singletonList("a"), "on", on("field", "OWN")));
	}

	/** Those the compiler makes have other names on every build. */
	@Test
	void noMethodsOfTheCompiler() {
		assertEquals("NO_SUCH_METHOD", code("lambda$lambda$0", Collections.emptyList()));
	}

	@Test
	void turnsJsonIntoEveryKindOfArgument() throws Exception {
		assertEquals("true 1 2 3 4 5.5 6.0 h i j GREEN BlockPos{x=1, y=64, z=2} text",
				call("all", true, 1.0, 2.0, 3.0, 4.0, 5.5, 6.0, "h", "i", "j", "green", AT, "text"));
		assertEquals("1 2 true 3.0", call("boxes", 1.0, 2.0, true, 3.0));
		assertEquals("null null null null", call("boxes", null, null, null, null));
		assertEquals("player", call("text", "player"));
		for (List<Object> wrong : Arrays.<List<Object>>asList(Arrays.asList(1.5, null, null, null), Arrays.asList("1", null, null, null),
				Arrays.asList(3e9, null, null, null), Arrays.asList(null, null, 1.0, null), Arrays.asList(null, null, null), Arrays.asList(null, 1e18, null, null))) {
			assertEquals("NO_SUCH_METHOD", code("boxes", wrong), wrong.toString());
		}
		assertEquals("NO_SUCH_METHOD", code("add", Collections.singletonList(null))); // int can't be null
	}

	@Test
	void namesTheMethodsThatExist() throws Exception {
		BridgeError wrong = error("class", MACHINE, "method", "hello");
		assertEquals("NO_SUCH_METHOD", wrong.code());
		assertTrue(wrong.getMessage().contains("hello(java.lang.String)"), wrong.getMessage());
		BridgeError unknown = error("class", MACHINE, "method", "helo");
		assertTrue(unknown.getMessage().contains("hello(java.lang.String)"), unknown.getMessage());
		assertFalse(unknown.getMessage().contains("lambda$"), unknown.getMessage());
		assertTrue(error("class", MACHINE, "field", "enrgy").getMessage().contains("energy"));
		assertEquals("NO_SUCH_FIELD", code("class", MACHINE, "field", "enrgy"));
		assertEquals("NO_SUCH_CLASS", code("class", "example.mod.Machin", "method", "hello"));

		BridgeError several = error("class", MACHINE, "method", "overloaded", "args", Collections.singletonList(1.0));
		assertEquals("SEVERAL_METHODS", several.code());
		assertTrue(several.getMessage().contains("overloaded(int)") && several.getMessage().contains("overloaded(long)")
				&& !several.getMessage().contains("String"), several.getMessage());
		assertEquals("long", call("overloaded(long)", 1.0));
		assertEquals("text", call("overloaded", "a"));
		assertEquals("text", call("overloaded( java.lang.String )", "a"));
		assertEquals("NO_SUCH_METHOD", code("overloaded(byte)", Collections.singletonList(1.0)));
	}

	@Test
	void handsOverTheWorldOfThatThread() throws Exception {
		Minecraft.Server server = client.getSingleplayerServer();
		assertEquals(System.identityHashCode(server.level) + " " + System.identityHashCode(server.player) + " server", call("where", "level", "player", "server"));
		assertEquals(System.identityHashCode(client.level) + " " + System.identityHashCode(client.player) + " null",
				value("class", MACHINE, "method", "where", "args", Arrays.asList("level", "player", null), "thread", "client"));
	}

	@Test
	void resultsAreShortText() throws Exception {
		Map<?, ?> many = run("class", MACHINE, "method", "many");
		assertEquals(50, ((List<?>) many.get("value")).size());
		assertEquals(60, many.get("count"));
		assertEquals("[1, 2, 3]", call("array").toString());
		assertEquals("{a=[1, 2]}", call("map").toString());
		assertTrue(((Map<?, ?>) call("map")).get("a") instanceof String);
		assertEquals(2001, ((String) call("longText")).length());
		assertEquals("NaN", call("notANumber"));
		assertTrue(((String) call("unprintable")).contains("IllegalStateException"));
		assertTrue(call("changing").toString().contains("the call worked"));
	}

	@Test
	void reportsWhatTheMethodThrows() {
		BridgeError e = error("class", MACHINE, "method", "fail", "args", Collections.singletonList(20.0));
		assertEquals("CALL_FAILED", e.code());
		assertTrue(e.getMessage().contains("java.lang.IllegalArgumentException: not like this"), e.getMessage());
		assertTrue(e.getMessage().contains("example.mod.Machine.fail(Machine.java:"), e.getMessage());
		assertEquals(8, e.getMessage().split("\n\tat ").length - 1);
		assertEquals("CALL_FAILED", code("recurse", Collections.emptyList()));
		assertEquals("CALL_FAILED", code("class", "example.mod.Broken", "method", "number"));
		assertEquals("CALL_FAILED", code("class", "example.mod.Broken", "field", "VALUE"));
		assertEquals("CALL_FAILED", code("class", "example.mod.Broken", "method", "number", "thread", "client"));
	}

	@Test
	void aCallThatTakesTooLongMayGoOn() throws Exception {
		BridgeError e = error("class", MACHINE, "method", "sleep", "args", Collections.singletonList(1300.0));
		assertEquals("GAME_NOT_RESPONDING", e.code());
		assertTrue(e.getMessage().contains("began"), e.getMessage());
		int touched = Other.touched();
		allow("example.mod2");
		BridgeError waiting = error("class", "example.mod2.Other", "method", "touch"); // behind the one that sleeps
		assertEquals("GAME_NOT_RESPONDING", waiting.code());
		assertFalse(waiting.getMessage().contains("began"), waiting.getMessage());
		Thread.sleep(700);
		assertEquals(touched, Other.touched()); // and never later
		assertEquals("GAME_NOT_RESPONDING", assertThrows(BridgeError.class, () -> {
			allow("example.mod");
			run("class", MACHINE, "method", "sleep", "args", Collections.singletonList(1200.0), "thread", "client");
		}).code());
	}

	@Test
	void refusesWhereNothingMayChange() {
		for (String thread : new String[] {"server", "client"}) {
			client.level = new ClientLevel();
			client.singleplayer = true;
			client.worldFolder = "My World";
			assertEquals("OTHER_WORLD", code("class", MACHINE, "method", "nothing", "thread", thread), thread);
			client.singleplayer = false;
			assertEquals("MULTIPLAYER_REFUSED", code("class", MACHINE, "method", "nothing", "thread", thread), thread);
		}
		client.level = null;
		assertEquals("NOT_IN_WORLD", code("class", MACHINE, "method", "nothing"));
	}

	@Test
	void refusesArgumentsThatMakeNoSense() {
		for (Object[] wrong : new Object[][] {{}, {"class", MACHINE}, {"method", "hello"}, {"class", MACHINE, "method", "a", "field", "b"},
				{"class", MACHINE, "method", "hello", "args", "Bob"}, {"class", MACHINE, "field", "COUNT", "args", Collections.singletonList(1.0)},
				{"class", MACHINE, "method", "hello", "thread", "render"}, {"class", MACHINE, "method", "add", "on", "INSTANCE"},
				{"class", MACHINE, "method", "add", "on", on("field", 1.0)}, {"class", MACHINE, "method", "add", "on", on("other", "a")},
				{"method", "add", "on", on("block_entity", "here")}, {"method", "add", "on", on("field", "INSTANCE")},
				{"class", MACHINE, "method", "hello("}, {"class", MACHINE, "method", "a.b"}}) {
			assertEquals("BAD_REQUEST", code(wrong), Arrays.toString(wrong));
		}
	}

	@Test
	void aVersionWithoutTheNamesSaysSo() {
		game = new Game(Names.load("few", "mojang"), client);
		new Call(game, Collections.singletonList("example.mod"), 500).addTo(operations);
		assertEquals("NOT_ON_THIS_VERSION", code("class", MACHINE, "method", "nothing"));
	}
}

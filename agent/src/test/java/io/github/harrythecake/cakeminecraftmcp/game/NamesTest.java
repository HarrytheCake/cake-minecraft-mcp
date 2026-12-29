package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class NamesTest {
	static class Gui {
		private String screen() {
			return "title";
		}
	}

	static class Base {
		private final int hidden = 7;

		static String shared() {
			return "one";
		}
	}

	static class Client extends Base {
		String screen = "title";
		Gui gui = new Gui();

		String getOverlay() {
			throw new IllegalStateException("from the game");
		}
	}

	final Names old = Names.load("1.20.4", "mojang");
	final Names recent = Names.load("26.4.1", "mojang");
	final Client client = new Client();

	static String code(Executable e) {
		return assertThrows(BridgeError.class, e).code();
	}

	@Test
	void readsAField() {
		assertEquals("title", old.follow(client, "client.screen"));
	}

	@Test
	void followsAPath() {
		assertEquals("title", recent.follow(client, "client.screen"));
	}

	@Test
	void stopsAtNull() {
		client.gui = null;
		assertNull(recent.follow(client, "client.screen"));
	}

	@Test
	void findsPrivateAndStaticMembersOfParents() {
		assertEquals(7, Names.step(Client.class, client, "hidden"));
		assertEquals("one", Names.step(Client.class, null, "shared()"));
	}

	@Test
	void saysWhichNameIsMissing() {
		BridgeError e = assertThrows(BridgeError.class, () -> old.follow(client, "client.level"));
		assertEquals("NOT_ON_THIS_VERSION", e.code());
		assertTrue(e.getMessage().contains("client.level") && e.getMessage().contains("1.20.4"), e.getMessage());
		assertEquals("NOT_ON_THIS_VERSION", code(() -> old.get("nothing")));
	}

	/** The names of 1.20.4 with one of them changed, or removed if the value is null. */
	/** The names of 1.20.4 with these pairs of key and value changed. A null removes the key. */
	static Names changed(String... pairs) {
		Properties names = new Properties();
		try (InputStream in = NamesTest.class.getResourceAsStream("/names/1.20.4-mojang.properties")) {
			names.load(in);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		for (int i = 0; i < pairs.length; i += 2) {
			if (pairs[i + 1] == null) names.remove(pairs[i]);
			else names.setProperty(pairs[i], pairs[i + 1]);
		}
		return new Names("1.20.4", names);
	}

	@Test
	void checksAPathWithoutRunningIt() {
		assertEquals(String.class, recent.check(Client.class, "client.screen"));
		assertEquals(String.class, old.check(Client.class, "client.overlay")); // calling it would fail
		assertEquals(int.class, changed("a", "hidden").check(Client.class, "a"));
		BridgeError e = assertThrows(BridgeError.class, () -> old.check(Client.class, "client.level"));
		assertEquals("NOT_ON_THIS_VERSION", e.code());
		assertTrue(e.getMessage().contains("client.level") && e.getMessage().contains("1.20.4"), e.getMessage());
		assertEquals("NOT_ON_THIS_VERSION", code(() -> changed("a", "gui.nothing()").check(Client.class, "a")));
		assertEquals("NOT_ON_THIS_VERSION", code(() -> old.check(Client.class, "nothing")));
	}

	@Test
	void keepsTheGamesOwnErrors() {
		IllegalStateException e = assertThrows(IllegalStateException.class, () -> old.follow(client, "client.overlay"));
		assertEquals("from the game", e.getMessage());
	}

	static class Mod extends Base {
		final String hidden = "a mod's own";

		int twice(int n) {
			return 2 * n;
		}

		void turn(float to, boolean now) {
			seen = to + " " + now;
		}

		int twice(String s) {
			throw new IllegalStateException("wrong overload");
		}

		void show(CharSequence text) {
			seen = text;
		}

		Object seen;
	}

	/** Mods add members with any name to their own classes. */
	@Test
	void aMemberIsLookedUpInTheClassTheNamesFileMeans() {
		Mod mod = new Mod();
		assertEquals(7, changed("a", "hidden").follow(Base.class, mod, "a"));
		assertEquals("a mod's own", changed("a", "hidden").follow(mod, "a"));
	}

	@Test
	void callsAMethodWithArguments() {
		Mod mod = new Mod();
		assertEquals(6, changed("a", "twice").call(Mod.class, mod, "a", 3));
		changed("a", "show").call(Mod.class, mod, "a", "text"); // declared with a parent type
		assertEquals("text", mod.seen);
		changed("a", "show").call(Mod.class, mod, "a", new Object[] {null});
		assertNull(mod.seen);
		assertEquals("NOT_ON_THIS_VERSION", code(() -> changed("a", "gone").call(Mod.class, mod, "a", 3)));

		changed("a", "turn").call(Mod.class, mod, "a", 1.5f, true);
		assertEquals("1.5 true", mod.seen);
		assertEquals("NOT_ON_THIS_VERSION", code(() -> changed("a", "turn").call(Mod.class, mod, "a", 1.5, true))); // a double

		changed("a", "twice").checkCall(Mod.class, "a", int.class);
		changed("a", "show").checkCall(Mod.class, "a", String.class);
		assertEquals("NOT_ON_THIS_VERSION", code(() -> changed("a", "twice").checkCall(Mod.class, "a", long.class)));
	}

	@Test
	void setsAField() {
		Mod mod = new Mod();
		changed("a", "seen").set(Mod.class, mod, "a", 5);
		assertEquals(5, mod.seen);
	}

	interface Text {
		String text();
	}

	interface Label extends Text {}

	static class Labelled {
		Label label = () -> "hi";
	}

	@Test
	void findsMethodsOfInterfaces() {
		assertEquals("hi", changed("a", "label.text()").follow(new Labelled(), "a"));
		assertEquals(String.class, changed("a", "label.text()").check(Labelled.class, "a"));
	}

	@Test
	void unknownVersionOrSet() {
		assertEquals("NOT_ON_THIS_VERSION", code(() -> Names.load("0.1", "mojang")));
		assertEquals("NOT_ON_THIS_VERSION", code(() -> Names.load("../1.20.4", "mojang")));
	}

	@Test
	void aReleaseCloseToOneOfOursUsesItsFile() {
		assertEquals(Names.load("1.20.1", "mojang").get("list.left"), Names.load("1.20.2", "mojang").get("list.left"));
		assertFalse(Names.load("1.20.3", "mojang").has("list.left"));
		assertTrue(Names.load("1.12", "mcp").has("client.open_world"));
		BridgeError missing = assertThrows(BridgeError.class, () -> Names.load("1.20.2", "mojang").get("no.such"));
		assertTrue(missing.getMessage().contains("1.20.2"), missing.getMessage());
		assertEquals("NOT_ON_THIS_VERSION", code(() -> Names.load("1.12", "mojang")));
	}

	@Test
	void yarnHasFilesOfItsOwn() {
		assertEquals("net.minecraft.client.MinecraftClient", Names.load("1.20.4", "yarn").get("client.class"));
		assertEquals("NOT_ON_THIS_VERSION", code(() -> Names.load("26.4.1", "yarn"))); // it ends before
	}

	@Test
	void someNamesAreOptional() {
		assertTrue(old.has("client.overlay"));
		assertFalse(Names.load("1.12.2", "mcp").has("client.overlay"));
	}
}

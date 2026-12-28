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
	static Names changed(String key, String value) {
		Properties names = new Properties();
		try (InputStream in = NamesTest.class.getResourceAsStream("/names/1.20.4-mojang.properties")) {
			names.load(in);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		if (value == null) names.remove(key);
		else names.setProperty(key, value);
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

	@Test
	void unknownVersionOrSet() {
		assertEquals("NOT_ON_THIS_VERSION", code(() -> Names.load("0.1", "mojang")));
		assertEquals("NOT_ON_THIS_VERSION", code(() -> Names.load("../1.20.4", "mojang")));
	}

	@Test
	void someNamesAreOptional() {
		assertTrue(old.has("client.overlay"));
		assertFalse(Names.load("1.12.2", "mcp").has("client.overlay"));
	}
}

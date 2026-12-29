package io.github.harrythecake.cakeminecraftmcp.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SessionTest {
	static final String TOKEN = String.join("", Collections.nCopies(32, "a7"));

	@TempDir
	Path dir;

	void write(int protocol, String token) throws IOException {
		String s = "{\"protocol\":" + protocol + ",\"game_id\":\"a-1\",\"token\":\"" + token
				+ "\",\"mc_version\":\"1.20.4\",\"names\":\"mojang\"}";
		Files.write(dir.resolve("session.json"), s.getBytes(StandardCharsets.UTF_8));
	}

	@Test
	void reads() throws IOException {
		write(1, TOKEN);
		Session s = Session.read(dir);
		assertEquals("a-1", s.gameId);
		assertEquals(TOKEN, s.token);
		assertEquals("1.20.4", s.mcVersion);
		assertEquals("mojang", s.names);
	}

	Session withOptions(String options) throws IOException {
		write(1, TOKEN);
		String s = new String(Files.readAllBytes(dir.resolve("session.json")), StandardCharsets.UTF_8);
		Files.write(dir.resolve("session.json"), s.replace("}", options + "}").getBytes(StandardCharsets.UTF_8));
		return Session.read(dir);
	}

	@Test
	void readsTheOptions() throws IOException {
		for (String none : new String[] {"", ",\"options\":{}", ",\"options\":{\"quiet_start\":false,\"later\":1}"}) {
			assertFalse(withOptions(none).quietStart, none);
			assertFalse(withOptions(none).ignoreInput, none);
		}
		assertTrue(withOptions(",\"options\":{\"quiet_start\":true}").quietStart);
		assertFalse(withOptions(",\"options\":{\"quiet_start\":true}").ignoreInput);
		assertFalse(withOptions("").allowOtherWorlds);
		assertTrue(withOptions(",\"options\":{\"allow_other_worlds\":true}").allowOtherWorlds);
		assertTrue(withOptions(",\"options\":{\"ignore_input\":true}").ignoreInput);
		// an option we'd misread must not look as if it worked
		for (String wrong : new String[] {",\"options\":true", ",\"options\":{\"ignore_input\":\"true\"}"}) {
			assertTrue(assertThrows(IOException.class, () -> withOptions(wrong)).getMessage().contains("option"), wrong);
		}
	}

	@Test
	void readsWhatMayBeCalled() throws IOException {
		assertTrue(withOptions("").allowedCalls.isEmpty());
		assertEquals("[a.b, c.D]", withOptions(",\"allowed_calls\":[\"a.b\",\"c.D\"]").allowedCalls.toString());
		for (String wrong : new String[] {",\"allowed_calls\":\"a.b\"", ",\"allowed_calls\":[1]"}) {
			assertTrue(assertThrows(IOException.class, () -> withOptions(wrong)).getMessage().contains("allowed_calls"), wrong);
		}
	}

	@Test
	void refusesShortToken() throws IOException {
		write(1, "abc");
		assertThrows(IOException.class, () -> Session.read(dir));
	}

	@Test
	void refusesOtherProtocolWithoutShowingTheToken() throws IOException {
		write(2, TOKEN);
		IOException e = assertThrows(IOException.class, () -> Session.read(dir));
		assertFalse(e.getMessage().contains(TOKEN));
	}

	@Test
	void brokenFileIsAnIoErrorWithoutTheToken() throws IOException {
		Files.write(dir.resolve("session.json"), ("{\"token\":\"" + TOKEN + "\"").getBytes(StandardCharsets.UTF_8));
		IOException e = assertThrows(IOException.class, () -> Session.read(dir));
		assertFalse(String.valueOf(e.getMessage()).contains(TOKEN));
	}

	@Test
	void writesGameFileWhole() throws IOException {
		write(1, TOKEN);
		Session.write(dir, "game.json", Collections.singletonMap("port", 1234));
		assertEquals("{\"port\":1234}", new String(Files.readAllBytes(dir.resolve("game.json")), StandardCharsets.UTF_8));
		assertFalse(Files.exists(dir.resolve("game.json.tmp")));
		assertTrue(Files.exists(dir.resolve("session.json")));
	}
}

package io.github.harrythecake.cakeminecraftmcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.Json;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Starts a second Java with the real agent jar and a stand-in game. */
class AgentTest {
	static final String TOKEN = String.join("", Collections.nCopies(32, "a7"));

	@TempDir
	Path dir;
	Process process;

	void launch(Path session, String... args) throws Exception {
		start("net.minecraft.client.FakeMain", session, args);
	}

	void start(String main, Path session, String... args) throws Exception {
		// only the test classes: the agent has to bring everything else itself
		String classes = new File(net.minecraft.client.Minecraft.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
		java.util.ArrayList<String> cmd = new java.util.ArrayList<>(java.util.Arrays.asList(
				System.getProperty("java.home") + "/bin/java", "-javaagent:" + System.getProperty("agent.jar") + "=" + session,
				"-cp", classes, main));
		cmd.addAll(java.util.Arrays.asList(args));
		process = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).redirectOutput(dir.resolve("out.txt").toFile()).start();
	}

	@AfterEach
	void end() throws Exception {
		process.destroyForcibly();
		assertTrue(process.waitFor(10, TimeUnit.SECONDS));
		// Windows can keep out.txt open for a moment after that, and then JUnit can't delete the folder
		for (int i = 0; ; i++) {
			try {
				Files.deleteIfExists(dir.resolve("out.txt"));
				return;
			} catch (IOException e) {
				if (i == 50) throw e;
				Thread.sleep(100);
			}
		}
	}

	List<String> output() throws Exception {
		return Files.readAllLines(dir.resolve("out.txt"));
	}

	static Map<String, Object> call(int port, String op) throws Exception {
		return call(port, op, "{}");
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> call(int port, String op, String body) throws Exception {
		HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/v1/" + op).openConnection();
		c.setRequestMethod("POST");
		c.setRequestProperty("Authorization", "Bearer " + TOKEN);
		c.setDoOutput(true);
		c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
		try (InputStream in = c.getInputStream()) {
			byte[] buf = new byte[65536];
			int n = 0;
			for (int r; (r = in.read(buf, n, buf.length - n)) > 0; ) n += r;
			return (Map<String, Object>) Json.parse(new String(buf, 0, n, StandardCharsets.UTF_8));
		}
	}

	@Test
	void reportsAndStops() throws Exception {
		Files.write(dir.resolve("session.json"), ("{\"protocol\":1,\"game_id\":\"a-1\",\"token\":\"" + TOKEN
				+ "\",\"mc_version\":\"1.20.4\",\"names\":\"mojang\"}").getBytes(StandardCharsets.UTF_8));
		launch(dir);
		Path file = dir.resolve("game.json");
		for (int i = 0; i < 100 && !Files.exists(file); i++) Thread.sleep(100);
		Map<?, ?> game = (Map<?, ?>) Json.parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
		assertEquals("a-1", game.get("game_id"));
		assertEquals("1.20.4", game.get("mc_version"));
		assertEquals(1.0, game.get("protocol"));
		assertTrue(((Double) game.get("pid")) > 0);
		assertTrue(Math.abs(System.currentTimeMillis() - (Double) game.get("started_ms")) < 30_000);
		int port = ((Double) game.get("port")).intValue();

		assertEquals("{state=title, screen=TitleScreen, singleplayer=false, multiplayer=false, tick=null, not_available=[]}", call(port, "status").get("result").toString());
		assertEquals("{width=854, height=480}", call(port, "window").get("result").toString().replace(".0", ""));
		assertEquals("{before={state=title, screen=TitleScreen, singleplayer=false, multiplayer=false, tick=null}, after={state=menu, screen=OptionsScreen, singleplayer=false, multiplayer=false, tick=null}}",
				call(port, "click", "{\"x\":10,\"y\":20}").get("result").toString());
		assertEquals("NOT_IN_WORLD", ((Map<?, ?>) call(port, "command", "{\"command\":\"time set day\"}").get("error")).get("code"));
		String closed = call(port, "open_screen", "{\"close\":true}").toString();
		assertTrue(closed.contains("after={state=title, screen=TitleScreen"), closed);
		String screen = call(port, "screen").toString();
		assertTrue(screen.contains("text=Options..., x=100.0"), screen);
		String clicked = call(port, "click", "{\"text\":\"options...\"}").toString();
		assertTrue(clicked.contains("after={state=menu, screen=OptionsScreen") && clicked.contains("clicked={id=2.0, type=Button"), clicked);
		assertEquals("{count=0.0, mods=[]}", call(port, "mods").get("result").toString());
		Map<?, ?> picture = (Map<?, ?>) call(port, "screenshot").get("result");
		assertTrue(Files.isRegularFile(dir.resolve("screenshots").resolve("bridge-a-1-1.png")), picture.toString());
		assertEquals(40.0, picture.get("width"));
		assertTrue(call(port, "screenshot", "{\"max_size\":20}").toString().contains("bridge-a-1-2-small.png"));
		for (String wrong : new String[] {"{}", "{\"x\":\"a\",\"y\":1}", "{\"x\":-1,\"y\":1}", "{\"x\":1,\"y\":480}", "{\"x\":1,\"y\":1,\"button\":3}"}) {
			assertEquals("BAD_REQUEST", ((Map<?, ?>) call(port, "click", wrong).get("error")).get("code"), wrong);
		}
		assertEquals(true, call(port, "stop").get("ok"));
		assertTrue(process.waitFor(5, TimeUnit.SECONDS));
		assertEquals(0, process.exitValue());
		assertTrue(output().contains("init by main"), "the agent initialised the game: " + output());
		assertTrue(output().contains("properties true"), "a property is no text, so the game can't store them: " + output());
		assertTrue(output().contains("window [create 854x480] modifiers 3"), "changed without an option: " + output());
		assertTrue(output().contains("mouse [relative false]"), "the mouse was captured: " + output());
		assertFalse(output().toString().contains(TOKEN));
	}

	@Test
	void theOptionsReachTheLibraryAndClicksStillWork() throws Exception {
		Files.write(dir.resolve("session.json"), ("{\"protocol\":1,\"game_id\":\"a-1\",\"token\":\"" + TOKEN + "\",\"mc_version\":\"1.20.4\","
				+ "\"names\":\"mojang\",\"options\":{\"quiet_start\":true,\"ignore_input\":true}}").getBytes(StandardCharsets.UTF_8));
		launch(dir);
		Path file = dir.resolve("game.json");
		for (int i = 0; i < 100 && !Files.exists(file); i++) Thread.sleep(100);
		Map<?, ?> game = (Map<?, ?>) Json.parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
		int port = ((Double) game.get("port")).intValue();
		String click = call(port, "click", "{\"x\":10,\"y\":20}").toString();
		assertTrue(click.contains("OptionsScreen"), click);
		assertTrue(output().contains("window [SDL_WINDOW_ACTIVATE_WHEN_SHOWN=0, create 854x480] modifiers 0"), output().toString());
		call(port, "stop"); // Windows may keep the output of a killed process open for a while
		assertTrue(process.waitFor(5, TimeUnit.SECONDS));
	}

	@Test
	void onlyTheProfileAllowsOtherWorlds() throws Exception {
		for (boolean allowed : new boolean[] {false, true}) {
			Path folder = Files.createDirectory(dir.resolve("s" + allowed));
			Files.write(folder.resolve("session.json"), ("{\"protocol\":1,\"game_id\":\"a-1\",\"token\":\"" + TOKEN + "\",\"mc_version\":\"1.20.4\","
					+ "\"names\":\"mojang\",\"options\":{\"allow_other_worlds\":" + allowed + "}}").getBytes(StandardCharsets.UTF_8));
			launch(folder);
			Path file = folder.resolve("game.json");
			for (int i = 0; i < 100 && !Files.exists(file); i++) Thread.sleep(100);
			int port = ((Double) ((Map<?, ?>) Json.parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8))).get("port")).intValue();
			call(port, "open_screen", "{\"class\":\"net.minecraft.client.gui.screens.worldselection.SelectWorldScreen\"}");
			String click = call(port, "click", "{\"x\":10,\"y\":20}").toString();
			assertEquals(!allowed, click.contains("OTHER_WORLD"), click);
			call(port, "stop");
			assertTrue(process.waitFor(5, TimeUnit.SECONDS));
		}
	}

	@Test
	void withoutASessionTheGameRunsNormally() throws Exception {
		launch(dir.resolve("missing"), "end");
		assertTrue(process.waitFor(10, TimeUnit.SECONDS));
		assertEquals(0, process.exitValue());
		assertTrue(output().contains("game over"));
		assertTrue(output().contains("mouse [relative true]"), output().toString());
		assertEquals(1, output().stream().filter(l -> l.startsWith("[cake-minecraft-mcp]")).count(), output().toString());
		assertFalse(Files.exists(dir.resolve("game.json")));
	}

	@Test
	void aGameWithOtherNamesIsReportedAtOnce() throws Exception {
		otherNames("mojang", "net.minecraft.client.MinecraftClient", "names = \"yarn\"");
	}

	@Test
	void soIsAGameWithMojangsNamesInAProfileForYarn() throws Exception {
		otherNames("yarn", "net.minecraft.client.FakeMain", "names = \"mojang\"");
	}

	private void otherNames(String names, String game, String advice) throws Exception {
		Files.write(dir.resolve("session.json"), ("{\"protocol\":1,\"game_id\":\"a-1\",\"token\":\"" + TOKEN
				+ "\",\"mc_version\":\"1.20.4\",\"names\":\"" + names + "\"}").getBytes(StandardCharsets.UTF_8));
		start(game, dir);
		Path file = dir.resolve("error.json");
		for (int i = 0; i < 100 && !Files.exists(file); i++) Thread.sleep(100);
		Map<?, ?> error = (Map<?, ?>) Json.parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
		assertEquals("NOT_ON_THIS_VERSION", error.get("code"));
		assertTrue(error.get("message").toString().contains(advice), error.toString());
	}

	@Test
	void anUnknownVersionIsReportedToTheServer() throws Exception {
		Files.write(dir.resolve("session.json"), ("{\"protocol\":1,\"game_id\":\"a-1\",\"token\":\"" + TOKEN
				+ "\",\"mc_version\":\"0.1\",\"names\":\"mojang\"}").getBytes(StandardCharsets.UTF_8));
		launch(dir, "end");
		assertTrue(process.waitFor(10, TimeUnit.SECONDS));
		assertEquals(0, process.exitValue());
		String text = new String(Files.readAllBytes(dir.resolve("error.json")), StandardCharsets.UTF_8);
		Map<?, ?> error = (Map<?, ?>) Json.parse(text);
		assertEquals("NOT_ON_THIS_VERSION", error.get("code"));
		assertTrue(error.get("message").toString().contains("Minecraft 0.1 "), text);
		assertTrue((Double) error.get("pid") > 0 && (Double) error.get("started_ms") > 0, text);
		assertFalse(text.contains(TOKEN));
	}
}

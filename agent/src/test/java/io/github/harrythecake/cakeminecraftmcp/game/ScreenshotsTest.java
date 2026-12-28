package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.PictureWriter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScreenshotsTest {
	@TempDir
	Path run;
	final Minecraft client = new Minecraft();
	int[] size = {854, 480};
	Thread main;

	@BeforeEach
	void start() {
		PictureWriter.CALLS.clear();
		PictureWriter.delayMs = 0;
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

	Screenshots screenshots(String version, String set, long limitMs) {
		Game game = new Game(Names.load(version, set), client);
		return new Screenshots(game, () -> size, run.toFile(), "g-1", limitMs);
	}

	void check(String version, String set, String call) {
		Map<String, Object> result = screenshots(version, set, 5_000).take();
		File file = run.resolve("screenshots").resolve("bridge-g-1-1.png").toFile();
		assertEquals("{path=" + file.getAbsolutePath() + ", width=40, height=30}", result.toString());
		assertEquals("[" + call + " main]", PictureWriter.CALLS.toString());
	}

	@Test
	void callsTheMethodOf1204() {
		check("1.20.4", "mojang", "main 4");
	}

	@Test
	void callsTheMethodOf2641() {
		check("26.4.1", "mojang", "new 5 1");
	}

	@Test
	void callsTheMethodOf1122() {
		check("1.12.2", "mcp", "old 854x480");
	}

	@Test
	void waitsForAPictureThatIsWrittenLate() {
		PictureWriter.delayMs = 300;
		check("1.20.4", "mojang", "main 4");
	}

	@Test
	void neverOverwritesAPicture() throws Exception {
		Path old = run.resolve("screenshots").resolve("bridge-g-1-1.png");
		Files.createDirectories(old.getParent());
		Files.write(old, new byte[] {1});
		Screenshots screenshots = screenshots("1.20.4", "mojang", 5_000);
		assertTrue(screenshots.take().get("path").toString().endsWith("bridge-g-1-2.png"));
		assertTrue(screenshots.take().get("path").toString().endsWith("bridge-g-1-3.png"));
		assertEquals(1, Files.size(old));
	}

	@Test
	void aPictureThatNeverAppearsIsAnError() {
		PictureWriter.delayMs = -1;
		Screenshots screenshots = screenshots("1.20.4", "mojang", 200);
		assertEquals("SCREENSHOT_FAILED", assertThrows(BridgeError.class, screenshots::take).code());
	}

	@Test
	void checksItsNamesWithoutTakingAPicture() {
		screenshots("1.20.4", "mojang", 200).check();
		screenshots("26.4.1", "mojang", 200).check();
		screenshots("1.12.2", "mcp", 200).check();
		String[][] wrong = {{"screenshot.class", null}, {"screenshot.class", "net.minecraft.client.Gone"}, {"screenshot.method", "gone"},
				{"screenshot.args", "folder,name"}, {"screenshot.args", "folder,oops"}, {"screenshot.target", "gone()"}};
		for (String[] change : wrong) {
			Game game = new Game(NamesTest.changed(change[0], change[1]), client);
			Screenshots screenshots = new Screenshots(game, () -> size, run.toFile(), "g-1", 200);
			assertEquals("NOT_ON_THIS_VERSION", assertThrows(BridgeError.class, screenshots::check, change[0] + " " + change[1]).code());
			assertEquals("NOT_ON_THIS_VERSION", assertThrows(BridgeError.class, screenshots::take, change[0] + " " + change[1]).code());
		}
		assertTrue(PictureWriter.CALLS.isEmpty());
	}

	@Test
	void aMinimisedWindowIsAnError() {
		size = new int[] {0, 0};
		Screenshots screenshots = screenshots("1.20.4", "mojang", 200);
		BridgeError e = assertThrows(BridgeError.class, screenshots::take);
		assertEquals("SCREENSHOT_FAILED", e.code());
		assertTrue(e.getMessage().contains("window is minimised"), e.getMessage());
		assertTrue(PictureWriter.CALLS.isEmpty());
	}
}

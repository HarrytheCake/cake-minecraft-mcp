package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.PictureWriter;
import net.minecraft.client.multiplayer.ClientLevel;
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
		Map<String, Object> result = screenshots(version, set, 5_000).take(Collections.emptyMap());
		File file = run.resolve("screenshots").resolve("bridge-g-1-1.png").toFile();
		assertEquals("{path=" + file.getAbsolutePath() + ", width=40, height=30}", result.toString());
		assertEquals("[" + call + " main]", PictureWriter.CALLS.toString());
	}

	Map<String, Object> take(Object maxSize) {
		return screenshots("1.20.4", "mojang", 5_000).take(Collections.singletonMap("max_size", maxSize));
	}

	@Test
	void aBigPictureGetsASmallerCopy() throws Exception {
		Map<String, Object> result = take(16.0);
		assertEquals("40 30", result.get("width") + " " + result.get("height")); // of the full one
		File small = new File(result.get("small").toString());
		assertEquals("bridge-g-1-1-small.png", small.getName());
		assertEquals(new File(result.get("path").toString()).getParentFile(), small.getParentFile());
		BufferedImage picture = ImageIO.read(small);
		assertEquals("16x12", picture.getWidth() + "x" + picture.getHeight());
		assertEquals(0xFF000000, picture.getRGB(0, 0));
		assertEquals(0xFF000000, picture.getRGB(7, 11));
		assertEquals(0xFFFFFFFF, picture.getRGB(8, 0));

		BufferedImage odd = ImageIO.read(new File(take(3.0).get("small").toString()));
		assertEquals("3x2", odd.getWidth() + "x" + odd.getHeight());
		assertEquals(0xFF808080, odd.getRGB(1, 1)); // half black, half white
		assertEquals(0xFF000000, odd.getRGB(0, 0));
		BufferedImage tiny = ImageIO.read(new File(take(1.0).get("small").toString()));
		assertEquals("1x1", tiny.getWidth() + "x" + tiny.getHeight());
	}

	@Test
	void aSmallPictureGetsNoCopy() {
		assertFalse(take(40.0).containsKey("small"));
		assertFalse(take(null).containsKey("small"));
		for (Object wrong : new Object[] {0.0, -5.0, "a"}) assertEquals("BAD_REQUEST", assertThrows(BridgeError.class, () -> take(wrong)).code());
	}

	@Test
	void noPictureOnAServer() {
		client.level = new ClientLevel();
		assertEquals("MULTIPLAYER_REFUSED", assertThrows(BridgeError.class, () -> take(null)).code());
		assertTrue(PictureWriter.CALLS.isEmpty());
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
		assertTrue(screenshots.take(Collections.emptyMap()).get("path").toString().endsWith("bridge-g-1-2.png"));
		assertTrue(screenshots.take(Collections.emptyMap()).get("path").toString().endsWith("bridge-g-1-3.png"));
		assertEquals(1, Files.size(old));
	}

	@Test
	void aPictureThatNeverAppearsIsAnError() {
		PictureWriter.delayMs = -1;
		Screenshots screenshots = screenshots("1.20.4", "mojang", 200);
		assertEquals("SCREENSHOT_FAILED", assertThrows(BridgeError.class, () -> screenshots.take(Collections.emptyMap())).code());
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
			assertEquals("NOT_ON_THIS_VERSION", assertThrows(BridgeError.class, () -> screenshots.take(Collections.emptyMap()), change[0] + " " + change[1]).code());
		}
		assertTrue(PictureWriter.CALLS.isEmpty());
	}

	@Test
	void aMinimisedWindowIsAnError() {
		size = new int[] {0, 0};
		Screenshots screenshots = screenshots("1.20.4", "mojang", 200);
		BridgeError e = assertThrows(BridgeError.class, () -> screenshots.take(Collections.emptyMap()));
		assertEquals("SCREENSHOT_FAILED", e.code());
		assertTrue(e.getMessage().contains("window is minimised"), e.getMessage());
		assertTrue(PictureWriter.CALLS.isEmpty());
	}
}

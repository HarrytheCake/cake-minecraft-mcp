package bridgetestbed;

import java.nio.file.Files;
import java.nio.file.Paths;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.fml.common.Mod;

/** Does nothing, unless one of two files in the run folder asks for a real crash. */
@Mod("bridge_testbed")
public class BridgeTestbed {
	public BridgeTestbed() {
		crashIf("crash-loading");
		MinecraftForge.EVENT_BUS.addListener((TickEvent.ClientTickEvent tick) -> crashIf("crash-now"));
	}

	private static void crashIf(String file) {
		if (Files.exists(Paths.get(file))) throw new IllegalStateException("The file " + file + " asked for this crash");
	}
}

package bridgetestbed;

import java.nio.file.Files;
import java.nio.file.Paths;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

/** Does nothing, unless one of two files in the run folder asks for a real crash. */
@Mod("bridge_testbed")
public class BridgeTestbed {
	public BridgeTestbed() {
		crashIf("crash-loading");
		NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post tick) -> crashIf("crash-now"));
	}

	private static void crashIf(String file) {
		if (Files.exists(Paths.get(file))) throw new IllegalStateException("The file " + file + " asked for this crash");
	}
}

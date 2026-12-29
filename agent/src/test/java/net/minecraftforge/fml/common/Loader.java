package net.minecraftforge.fml.common;

import java.util.Collections;
import java.util.List;

/** Stand-in for Forge's loader of 1.12.2. */
public class Loader {
	public static Loader instance() {
		return new Loader();
	}

	public List<Mod> getActiveModList() {
		return Collections.singletonList(new Mod());
	}

	static class Mod {
		public String getModId() {
			return "mcp";
		}

		public String getVersion() {
			return "9.42";
		}
	}
}

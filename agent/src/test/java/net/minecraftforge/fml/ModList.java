package net.minecraftforge.fml;

import java.util.ArrayList;
import java.util.List;

/** Stand-in for the loader's list. A version is an object there, known by an interface. */
public class ModList {
	private static final ModList INSTANCE = new ModList();
	private final List<Info> mods = new ArrayList<>();

	private ModList() {
		mods.add(new Info("minecraft", "1.20.1"));
		mods.add(new Info("jei", "15.2"));
	}

	public static ModList get() {
		return INSTANCE;
	}

	public List<Info> getMods() {
		return mods;
	}

	static class Info {
		private final String id;
		private final Comparable<String> version;

		Info(String id, String version) {
			this.id = id;
			this.version = version;
		}

		public String getModId() {
			return id;
		}

		public Comparable<String> getVersion() {
			return version;
		}
	}
}

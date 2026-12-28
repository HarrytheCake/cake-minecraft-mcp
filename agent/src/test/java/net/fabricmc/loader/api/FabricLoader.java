package net.fabricmc.loader.api;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Stand-in for the loader's public API. The parts behind it aren't public, as in the real one. */
public interface FabricLoader {
	static FabricLoader getInstance() {
		return Impl.INSTANCE;
	}

	Collection<ModContainer> getAllMods();

	final class Impl implements FabricLoader {
		static final Impl INSTANCE = new Impl();
		public static final List<ModContainer> MODS = new ArrayList<>();

		private Impl() {}

		@Override
		public Collection<ModContainer> getAllMods() {
			return MODS;
		}

		public static void add(String id, String version) {
			MODS.add(() -> new ModMetadata() {
				@Override
				public String getId() {
					return id;
				}

				@Override
				public Version getVersion() {
					return () -> version;
				}
			});
		}
	}
}

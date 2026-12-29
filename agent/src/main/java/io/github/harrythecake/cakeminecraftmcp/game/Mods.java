package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The list of loaded mods, from the loader. */
final class Mods {
	private static final int MAX = 300;
	/** The class, the path to its list, the path to a mod's id and to its version. */
	private static final String[][] LOADERS = {
			{"net.fabricmc.loader.api.FabricLoader", "getInstance().getAllMods()", "getMetadata().getId()", "getMetadata().getVersion().getFriendlyString()"},
			{"net.neoforged.fml.ModList", "get().getMods()", "getModId()", "getVersion().toString()"},
			{"net.minecraftforge.fml.ModList", "get().getMods()", "getModId()", "getVersion().toString()"},
			{"net.minecraftforge.fml.common.Loader", "instance().getActiveModList()", "getModId()", "getVersion()"},
	};
	private Class<?> type;
	private String[] paths;

	Mods(ClassLoader game) {
		for (String[] loader : LOADERS) {
			try {
				type = Class.forName(loader[0], false, game);
				paths = loader;
				return;
			} catch (ClassNotFoundException e) {
				// another loader
			}
		}
		throw new BridgeError(Names.MISSING, "The bridge can list the mods only on Fabric, Forge and NeoForge.");
	}

	Map<String, Object> list() {
		Collection<?> all = (Collection<?>) Names.path(type, null, paths[1]);
		List<String> mods = new ArrayList<>();
		for (Object mod : all) {
			String line = ScreenReader.orElse("", () -> Names.path(mod.getClass(), mod, paths[2]).toString() + " " + Names.path(mod.getClass(), mod, paths[3]));
			if (!line.isEmpty()) mods.add(line);
		}
		Collections.sort(mods);
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("count", all.size());
		result.put("mods", mods.subList(0, Math.min(MAX, mods.size())));
		return result;
	}
}

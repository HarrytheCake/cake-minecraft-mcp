package io.github.harrythecake.cakeminecraftmcp.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import org.junit.jupiter.api.Test;

class ModsTest {
	/** A game with one loader. */
	private static ClassLoader only(String loader) {
		return new ClassLoader(ModsTest.class.getClassLoader()) {
			@Override
			protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
				boolean aLoader = name.startsWith("net.fabricmc.") || name.startsWith("net.minecraftforge.") || name.startsWith("net.neoforged.");
				if (aLoader && !name.equals(loader)) throw new ClassNotFoundException(name);
				return super.loadClass(name, resolve);
			}
		};
	}

	@Test
	void eachLoaderIsAsked() {
		assertEquals("{count=2, mods=[jei 15.2, minecraft 1.20.1]}", new Mods(only("net.minecraftforge.fml.ModList")).list().toString());
		assertEquals("{count=2, mods=[jei 15.2, minecraft 1.20.1]}", new Mods(only("net.neoforged.fml.ModList")).list().toString());
		assertEquals("{count=1, mods=[mcp 9.42]}", new Mods(only("net.minecraftforge.fml.common.Loader")).list().toString());
	}

	@Test
	void aGameWithoutALoaderHasNoList() {
		assertEquals("NOT_ON_THIS_VERSION", assertThrows(BridgeError.class, () -> new Mods(only("none"))).code());
	}
}

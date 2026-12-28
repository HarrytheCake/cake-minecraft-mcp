package net.minecraft.core;

import net.minecraft.resources.ResourceKey;

public interface Holder<T> {
	class Reference<T> implements Holder<T> {
		private final String id;

		public Reference(String id) {
			this.id = id;
		}

		/** Fails for an item that was never registered, as in the game. */
		public ResourceKey<T> key() {
			if (id == null) throw new IllegalStateException("Trying to access unbound value");
			return new ResourceKey<>(id);
		}
	}
}

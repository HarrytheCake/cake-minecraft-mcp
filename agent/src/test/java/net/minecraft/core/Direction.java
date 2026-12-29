package net.minecraft.core;

import java.util.Locale;

public enum Direction {
	DOWN, UP, NORTH, SOUTH, WEST, EAST;

	@Override
	public String toString() {
		return name().toLowerCase(Locale.ROOT);
	}
}

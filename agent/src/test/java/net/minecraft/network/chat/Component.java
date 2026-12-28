package net.minecraft.network.chat;

/** Stand-in: text of the game. */
public interface Component {
	String getString();

	static Component literal(String text) {
		return () -> text;
	}
}

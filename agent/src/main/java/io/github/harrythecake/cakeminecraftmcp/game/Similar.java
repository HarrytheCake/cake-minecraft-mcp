package io.github.harrythecake.cakeminecraftmcp.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Names that somebody may have meant. */
final class Similar {
	private static final int MAX = 10;

	private Similar() {}

	/** The closest ones, or "none". What is in brackets, such as a method's parameters, doesn't count. */
	static String to(String name, Collection<String> known) {
		List<String> sorted = new ArrayList<>(known);
		sorted.sort(Comparator.comparingInt((String other) -> difference(name, other.split("\\(")[0])).thenComparing(Comparator.naturalOrder()));
		return sorted.isEmpty() ? "none" : String.join(", ", sorted.subList(0, Math.min(MAX, sorted.size())));
	}

	/** 0 if one contains the other, else how many letters have to change. */
	private static int difference(String a, String b) {
		String x = a.toLowerCase(Locale.ROOT);
		String y = b.toLowerCase(Locale.ROOT);
		if (x.contains(y) || y.contains(x)) return 0;
		int[] row = new int[y.length() + 1];
		for (int j = 0; j <= y.length(); j++) row[j] = j;
		for (int i = 1; i <= x.length(); i++) {
			int diagonal = row[0];
			row[0] = i;
			for (int j = 1; j <= y.length(); j++) {
				int above = row[j];
				row[j] = Math.min(Math.min(above, row[j - 1]) + 1, diagonal + (x.charAt(i - 1) == y.charAt(j - 1) ? 0 : 1));
				diagonal = above;
			}
		}
		return row[y.length()];
	}
}

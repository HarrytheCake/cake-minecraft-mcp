package io.github.harrythecake.cakeminecraftmcp.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Just enough JSON for the bridge, so it can't clash with the game's own libraries. */
public final class Json {
	private static final int MAX_DEPTH = 64;

	private final String in;
	private int pos;

	private Json(String in) {
		this.in = in;
	}

	public static Object parse(String text) {
		Json json = new Json(text);
		Object value = json.value(0);
		json.space();
		if (json.pos != text.length()) throw json.bad("unexpected text after the end");
		return value;
	}

	private IllegalArgumentException bad(String why) {
		return new IllegalArgumentException("Broken JSON at " + pos + ": " + why);
	}

	private void space() {
		while (pos < in.length() && " \t\r\n".indexOf(in.charAt(pos)) >= 0) pos++;
	}

	private char peek() {
		if (pos >= in.length()) throw bad("ends too early");
		return in.charAt(pos);
	}

	private void expect(char c) {
		if (peek() != c) throw bad("expected '" + c + "'");
		pos++;
	}

	private boolean take(char c) {
		if (peek() != c) return false;
		pos++;
		return true;
	}

	private Object value(int depth) {
		if (depth > MAX_DEPTH) throw bad("nested too deeply");
		space();
		switch (peek()) {
			case '{': return object(depth);
			case '[': return array(depth);
			case '"': return string();
			case 't': return word("true", Boolean.TRUE);
			case 'f': return word("false", Boolean.FALSE);
			case 'n': return word("null", null);
			default: return number();
		}
	}

	private Object word(String word, Object value) {
		if (!in.startsWith(word, pos)) throw bad("unknown word");
		pos += word.length();
		return value;
	}

	private Double number() {
		int start = pos;
		while (pos < in.length() && "+-.0123456789eE".indexOf(in.charAt(pos)) >= 0) pos++;
		String text = in.substring(start, pos);
		if (!text.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) throw bad("not a number");
		return Double.valueOf(text);
	}

	private Map<String, Object> object(int depth) {
		Map<String, Object> map = new LinkedHashMap<>();
		expect('{');
		space();
		if (take('}')) return map;
		do {
			space();
			String key = string();
			space();
			expect(':');
			map.put(key, value(depth + 1));
			space();
		} while (take(','));
		expect('}');
		return map;
	}

	private List<Object> array(int depth) {
		List<Object> list = new ArrayList<>();
		expect('[');
		space();
		if (take(']')) return list;
		do {
			list.add(value(depth + 1));
			space();
		} while (take(','));
		expect(']');
		return list;
	}

	private String string() {
		expect('"');
		StringBuilder out = new StringBuilder();
		while (true) {
			char c = peek();
			pos++;
			if (c == '"') return out.toString();
			if (c < ' ') throw bad("control character in text");
			out.append(c == '\\' ? escape() : c);
		}
	}

	private char escape() {
		char c = peek();
		pos++;
		switch (c) {
			case 'n': return '\n';
			case 't': return '\t';
			case 'r': return '\r';
			case 'b': return '\b';
			case 'f': return '\f';
			case '"': case '\\': case '/': return c;
			case 'u':
				String hex = in.substring(pos, Math.min(pos + 4, in.length()));
				if (!hex.matches("[0-9a-fA-F]{4}")) throw bad("bad \\u escape");
				pos += 4;
				return (char) Integer.parseInt(hex, 16);
			default: throw bad("unknown escape");
		}
	}

	public static String write(Object value) {
		StringBuilder out = new StringBuilder();
		write(out, value);
		return out.toString();
	}

	private static void write(StringBuilder out, Object value) {
		if (value == null || value instanceof Boolean) {
			out.append(value);
		} else if (value instanceof Number) {
			double d = ((Number) value).doubleValue();
			if (Double.isNaN(d) || Double.isInfinite(d)) throw new IllegalArgumentException("JSON has no " + d);
			if (d == Math.rint(d) && Math.abs(d) < 1L << 53) out.append((long) d);
			else out.append(value);
		} else if (value instanceof Map) {
			String sep = "{";
			for (Map.Entry<?, ?> e : ((Map<?, ?>) value).entrySet()) {
				out.append(sep);
				quote(out, String.valueOf(e.getKey()));
				out.append(':');
				write(out, e.getValue());
				sep = ",";
			}
			out.append(sep.equals("{") ? "{}" : "}");
		} else if (value instanceof Iterable) {
			String sep = "[";
			for (Object o : (Iterable<?>) value) {
				out.append(sep);
				write(out, o);
				sep = ",";
			}
			out.append(sep.equals("[") ? "[]" : "]");
		} else {
			quote(out, value.toString());
		}
	}

	private static void quote(StringBuilder out, String s) {
		out.append('"');
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c == '"' || c == '\\') out.append('\\').append(c);
			else if (c == '\n') out.append("\\n");
			else if (c == '\t') out.append("\\t");
			else if (c == '\r') out.append("\\r");
			else if (c < ' ') out.append(String.format("\\u%04x", (int) c));
			else out.append(c);
		}
		out.append('"');
	}
}

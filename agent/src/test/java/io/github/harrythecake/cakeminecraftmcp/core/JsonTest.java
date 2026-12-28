package io.github.harrythecake.cakeminecraftmcp.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Collections;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonTest {
	@Test
	void roundTrip() {
		String s = "{\"a\":[1,2.5,true,null],\"b\":\"line\\n\\u4e2d\\\"\"}";
		Object parsed = Json.parse(s);
		assertEquals("line\n\u4e2d\"", ((Map<?, ?>) parsed).get("b"));
		assertEquals(parsed, Json.parse(Json.write(parsed)));
	}

	@Test
	void wholeNumbersHaveNoDecimalPoint() {
		assertEquals("{\"n\":25599}", Json.write(Collections.singletonMap("n", 25599)));
		assertEquals("[1767000000000,2.5]", Json.write(java.util.Arrays.asList(1767000000000d, 2.5)));
	}

	@Test
	void escapesControlCharacters() {
		assertEquals("\"\\u0000\\t\\\\\"", Json.write("\0\t\\"));
	}

	@Test
	void rejectsBrokenInput() {
		for (String s : new String[] {"", "{} x", "{\"a\":}", "[1,]", "\"open", "nul", "{\"a\" 1}", "\"\\u12\"", "01x"}) {
			assertThrows(IllegalArgumentException.class, () -> Json.parse(s), s);
		}
	}

	@Test
	void rejectsDeepNesting() {
		String deep = String.join("", Collections.nCopies(200, "["));
		assertThrows(IllegalArgumentException.class, () -> Json.parse(deep));
	}
}

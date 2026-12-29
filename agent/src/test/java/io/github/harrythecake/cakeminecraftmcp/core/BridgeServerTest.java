package io.github.harrythecake.cakeminecraftmcp.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Talks to the real server over a plain socket, so every header is under the test's control. */
class BridgeServerTest {
	static final String TOKEN = SessionTest.TOKEN;
	static final String AUTH = "Authorization: Bearer " + TOKEN + "\r\n";

	BridgeServer server;
	int port;

	@BeforeEach
	void start() throws IOException {
		Map<String, BridgeServer.Operation> ops = new HashMap<>();
		ops.put("echo", args -> args);
		ops.put("status", args -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("state", "title");
			m.put("screen", "TitleScreen");
			m.put("singleplayer", false);
			m.put("multiplayer", false);
			m.put("tick", null);
			m.put("not_available", Collections.emptyList());
			return m;
		});
		ops.put("refuse", args -> { throw new BridgeError("NOT_IN_WORLD", "Open a world first."); });
		ops.put("crash", args -> { throw new IllegalStateException("secret detail"); });
		ops.put("broken", args -> { throw new NoSuchMethodError("secret detail"); });
		ops.put("memory", args -> { throw new OutOfMemoryError("secret detail"); });
		ops.put("deep", args -> { throw new StackOverflowError(); });
		ops.put("other", args -> { throw BridgeServerTest.<RuntimeException>sneaky(new Throwable("secret detail")); });
		ops.put("huge", args -> Collections.singletonMap("a", new Object() {
			@Override
			public String toString() {
				throw new OutOfMemoryError("secret detail"); // while the reply is written
			}
		}));
		ops.put("slow", args -> { Thread.sleep(300); return Collections.emptyMap(); });
		server = new BridgeServer(TOKEN, ops);
		port = server.start();
	}

	@SuppressWarnings("unchecked")
	static <T extends Throwable> T sneaky(Throwable t) throws T {
		throw (T) t;
	}

	@AfterEach
	void stop() {
		server.close();
	}

	String send(String method, String path, String host, String headers, String body) throws IOException {
		byte[] data = body.getBytes(StandardCharsets.UTF_8);
		String head = method + " " + path + " HTTP/1.1\r\nHost: " + host + "\r\nConnection: close\r\n" + headers
				+ "Content-Length: " + data.length + "\r\n\r\n";
		try (Socket s = new Socket(InetAddress.getLoopbackAddress(), port)) {
			s.setSoTimeout(5000);
			s.getOutputStream().write(head.getBytes(StandardCharsets.UTF_8));
			try {
				s.getOutputStream().write(data);
			} catch (IOException refusedEarly) {
				// the server may answer 413 without reading everything
			}
			InputStream in = s.getInputStream();
			java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
			byte[] buf = new byte[4096];
			for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
			return new String(out.toByteArray(), StandardCharsets.UTF_8);
		}
	}

	String post(String op, String headers, String body) throws IOException {
		return send("POST", "/v1/" + op, "127.0.0.1:" + port, headers, body);
	}

	static int status(String reply) {
		return Integer.parseInt(reply.split(" ")[1]);
	}

	static String body(String reply) {
		return reply.substring(reply.indexOf("\r\n\r\n") + 4);
	}

	static String example(String name) throws IOException {
		return new String(Files.readAllBytes(Paths.get(System.getProperty("protocol.dir"), name)), StandardCharsets.UTF_8).trim();
	}

	@Test
	void answersWithTheBody() throws IOException {
		String reply = post("echo", AUTH, "{\"a\":\"\u4e2d\"}");
		assertEquals(200, status(reply));
		assertEquals("{\"protocol\":1,\"ok\":true,\"result\":{\"a\":\"\u4e2d\"}}", body(reply));
	}

	@Test
	void emptyBodyMeansNoArguments() throws IOException {
		assertTrue(body(post("echo", AUTH, "")).endsWith("\"result\":{}}"));
	}

	@Test
	void repliesMatchTheSharedExamples() throws IOException {
		assertEquals(example("ok.json"), body(post("status", AUTH, "{}")));
		String refused = post("refuse", AUTH, "{}");
		assertEquals(200, status(refused));
		assertEquals(example("error.json"), body(refused));
	}

	@Test
	void refusesMissingOrWrongToken() throws IOException {
		assertEquals(401, status(post("echo", "", "{}")));
		assertEquals(401, status(post("echo", "Authorization: Bearer " + TOKEN.replace('a', 'b') + "\r\n", "{}")));
		assertEquals(401, status(post("echo", "Authorization: " + TOKEN + "\r\n", "{}")));
	}

	@Test
	void refusesWebPages() throws IOException {
		assertEquals(403, status(post("echo", AUTH + "Origin: http://example.com\r\n", "{}")));
		assertEquals(403, status(send("POST", "/v1/echo", "example.com", AUTH, "{}")));
		assertEquals(403, status(send("POST", "/v1/echo", "example.com:" + port, AUTH, "{}")));
		assertEquals(200, status(send("POST", "/v1/echo", "localhost:" + port, AUTH, "{}")));
	}

	@Test
	void refusesOtherMethodsAndPaths() throws IOException {
		assertEquals(405, status(send("GET", "/v1/echo", "127.0.0.1:" + port, AUTH, "")));
		assertEquals(404, status(post("nothing", AUTH, "{}")));
		assertEquals(404, status(send("POST", "/", "127.0.0.1:" + port, AUTH, "{}")));
	}

	@Test
	void refusesBadBodies() throws IOException {
		assertEquals(400, status(post("echo", AUTH, "[1]")));
		assertEquals(400, status(post("echo", AUTH, "{oops")));
		assertEquals(413, status(post("echo", AUTH, large(3_000_000))));
	}

	/** mc_play with 500 steps of five clicks each. */
	@Test
	void takesALongListOfSteps() throws IOException {
		assertEquals(200, status(post("echo", AUTH, large(200_000))));
	}

	static String large(int size) {
		return "{\"a\":\"" + String.join("", Collections.nCopies(size, "x")) + "\"}";
	}

	@Test
	void hidesDetailsOfUnexpectedErrors() throws IOException {
		String reply = body(post("crash", AUTH, "{}"));
		assertTrue(reply.contains("\"code\":\"INTERNAL\"") && reply.contains("IllegalStateException"), reply);
		assertFalse(reply.contains("secret detail"));
		assertTrue(body(post("broken", AUTH, "{}")).contains("NoSuchMethodError"));
	}

	@Test
	void everythingThrownGetsAnAnswerAndTheServerGoesOn() throws IOException {
		for (int round = 0; round < 3; round++) { // more often than the server has threads
			for (String op : new String[] {"memory", "huge", "deep", "other"}) {
				String reply = post(op, AUTH, "{}");
				assertTrue(reply.startsWith("HTTP/1.1 200") && reply.contains("\"ok\":false") && reply.contains("\"code\":\"INTERNAL\""), op + ": " + reply);
				assertFalse(reply.contains("secret detail"));
			}
		}
		assertTrue(body(post("memory", AUTH, "{}")).contains("OutOfMemoryError"));
		assertEquals(200, status(post("echo", AUTH, "{}")));
	}

	@Test
	void runsRequestsSideBySide() throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		long start = System.nanoTime();
		Future<String> a = pool.submit(() -> post("slow", AUTH, "{}"));
		Future<String> b = pool.submit(() -> post("slow", AUTH, "{}"));
		assertEquals(200, status(a.get()));
		assertEquals(200, status(b.get()));
		long ms = (System.nanoTime() - start) / 1_000_000;
		pool.shutdown();
		assertTrue(ms < 550, "took " + ms + " ms");
	}

	@Test
	void listensOnlyOnThisPc() throws IOException {
		assertTrue(server.address().getAddress().isLoopbackAddress());
		for (NetworkInterface net : Collections.list(NetworkInterface.getNetworkInterfaces())) {
			if (!net.isUp() || net.isLoopback()) continue;
			for (InetAddress a : Collections.list(net.getInetAddresses())) {
				if (!(a instanceof java.net.Inet4Address)) continue;
				try (Socket s = new Socket()) {
					s.connect(new java.net.InetSocketAddress(a, port), 300);
					throw new AssertionError("reachable on " + net.getName());
				} catch (IOException expected) {
					// refused, as it should be
				}
			}
		}
	}
}

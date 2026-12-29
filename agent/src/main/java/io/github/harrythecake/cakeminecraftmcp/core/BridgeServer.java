package io.github.harrythecake.cakeminecraftmcp.core;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Small web server for this PC only. Every request needs the session's token. */
public final class BridgeServer {
	/** One thing the bridge can do. */
	public interface Operation {
		Object run(Map<String, Object> args) throws Exception;
	}

	/** The longest list of steps for play needs more than 1 MiB. */
	private static final int MAX_BODY = 2 * 1024 * 1024;
	private static final String PREFIX = "/v1/";

	/** Written in advance, because later there may be no memory left for it. */
	private static final byte[] LAST_RESORT = bytes(error("INTERNAL", "The bridge failed. The game may be out of memory. See its log."));

	private final byte[] authorization;
	private final Map<String, Operation> operations;
	private HttpServer server;
	private ExecutorService threads;

	public BridgeServer(String token, Map<String, Operation> operations) {
		this.authorization = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
		this.operations = operations;
	}

	/** Starts on a free port and returns it. */
	public int start() throws IOException {
		server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
		threads = Executors.newFixedThreadPool(4, task -> {
			Thread t = new Thread(task, "cake-minecraft-mcp");
			t.setDaemon(true);
			return t;
		});
		server.setExecutor(threads);
		server.createContext("/", this::handle);
		server.start();
		return address().getPort();
	}

	InetSocketAddress address() {
		return server.getAddress();
	}

	public void close() {
		server.stop(0);
		threads.shutdownNow();
	}

	private void handle(HttpExchange http) throws IOException {
		try {
			answer(http);
		} finally {
			http.close();
		}
	}

	private void answer(HttpExchange http) throws IOException {
		int port = address().getPort();
		String host = http.getRequestHeaders().getFirst("Host");
		if (!("127.0.0.1:" + port).equals(host) && !("localhost:" + port).equals(host)) {
			refuse(http, 403, "Unexpected Host header.");
			return;
		}
		if (http.getRequestHeaders().containsKey("Origin")) {
			refuse(http, 403, "Web pages can't use the bridge.");
			return;
		}
		if (!"POST".equals(http.getRequestMethod())) {
			refuse(http, 405, "Use POST.");
			return;
		}
		String given = http.getRequestHeaders().getFirst("Authorization");
		if (given == null || !MessageDigest.isEqual(authorization, given.getBytes(StandardCharsets.UTF_8))) {
			refuse(http, 401, "Missing or wrong token.");
			return;
		}
		String path = http.getRequestURI().getPath();
		Operation operation = path.startsWith(PREFIX) ? operations.get(path.substring(PREFIX.length())) : null;
		if (operation == null) {
			refuse(http, 404, "Unknown operation.");
			return;
		}
		String body = body(http);
		if (body == null) {
			refuse(http, 413, "The request is larger than 2 MiB.");
			return;
		}
		Object args;
		try {
			args = body.trim().isEmpty() ? Collections.emptyMap() : Json.parse(body);
		} catch (IllegalArgumentException e) {
			refuse(http, 400, e.getMessage());
			return;
		}
		if (!(args instanceof Map)) {
			refuse(http, 400, "The body must be a JSON object.");
			return;
		}
		@SuppressWarnings("unchecked")
		Map<String, Object> map = (Map<String, Object>) args;
		send(http, 200, run(operation, map));
	}

	/** Always an answer: without one the caller would wait for nothing. */
	private static byte[] run(Operation operation, Map<String, Object> args) {
		try {
			try {
				Map<String, Object> reply = envelope(true);
				reply.put("result", operation.run(args));
				return bytes(reply); // a result that can't be written is an error of ours, not a broken reply
			} catch (BridgeError e) {
				return bytes(error(e.code(), e.getMessage()));
			} catch (Throwable e) {
				// Only the kind of error: messages may hold paths or player data. The game's log has the rest.
				Log.line("operation failed: " + e);
				return bytes(error("INTERNAL", "The bridge failed with " + e.getClass().getSimpleName() + ". See the game's log."));
			}
		} catch (Throwable e) {
			return LAST_RESORT;
		}
	}

	private static Map<String, Object> envelope(boolean ok) {
		Map<String, Object> reply = new LinkedHashMap<>();
		reply.put("protocol", Session.PROTOCOL);
		reply.put("ok", ok);
		return reply;
	}

	private static Map<String, Object> error(String code, String message) {
		Map<String, Object> error = new LinkedHashMap<>();
		error.put("code", code);
		error.put("message", message);
		Map<String, Object> reply = envelope(false);
		reply.put("error", error);
		return reply;
	}

	/** Returns null if the body is too large. Reads it to its end even then: otherwise the caller may lose the answer. */
	private static String body(HttpExchange http) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		InputStream in = http.getRequestBody();
		byte[] buffer = new byte[8192];
		for (int n; (n = in.read(buffer)) > 0; ) {
			if (out.size() <= MAX_BODY) out.write(buffer, 0, n);
		}
		if (out.size() > MAX_BODY) return null;
		return new String(out.toByteArray(), StandardCharsets.UTF_8);
	}

	private static void refuse(HttpExchange http, int status, String message) throws IOException {
		send(http, status, bytes(error("REFUSED", message)));
	}

	private static byte[] bytes(Map<String, Object> reply) {
		return Json.write(reply).getBytes(StandardCharsets.UTF_8);
	}

	private static void send(HttpExchange http, int status, byte[] data) throws IOException {
		http.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
		http.sendResponseHeaders(status, data.length);
		http.getResponseBody().write(data);
	}
}

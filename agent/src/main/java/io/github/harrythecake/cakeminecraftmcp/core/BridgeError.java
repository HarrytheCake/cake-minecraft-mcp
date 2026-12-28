package io.github.harrythecake.cakeminecraftmcp.core;

/** An error the caller can act on: a fixed code and a sentence that says what to do. */
public final class BridgeError extends RuntimeException {
	private static final long serialVersionUID = 1L;
	private final String code;

	public BridgeError(String code, String message) {
		super(message);
		this.code = code;
	}

	public String code() {
		return code;
	}
}

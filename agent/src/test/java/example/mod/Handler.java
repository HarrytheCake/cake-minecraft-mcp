package example.mod;

/** With a type of its own, so the compiler gives its children a second method that takes an Object. */
public class Handler<T> {
	public static final Handler<String> OF_ANOTHER_MOD = new example.mod2.TextHandler();
	public static final Handler<String> OWN = new Own();

	public String handle(T what) {
		return "base " + what;
	}

	public static class Own extends Handler<String> {
		@Override
		public String handle(String what) {
			return "own " + what;
		}
	}
}

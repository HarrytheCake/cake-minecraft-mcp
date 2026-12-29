package example.mod2;

import example.mod.Machine;

public class Other {
	public static final Machine MACHINE = new Machine();
	static int touched;

	static int touch() {
		return ++touched;
	}

	public static int touched() {
		return touched;
	}
}

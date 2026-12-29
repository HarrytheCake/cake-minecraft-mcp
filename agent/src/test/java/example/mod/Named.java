package example.mod;

public interface Named {
	default String title() {
		return "a title";
	}
}

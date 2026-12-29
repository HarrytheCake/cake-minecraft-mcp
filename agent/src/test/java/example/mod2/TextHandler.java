package example.mod2;

import example.mod.Handler;

public class TextHandler extends Handler<String> {
	@Override
	public String handle(String what) {
		Other.touch();
		return "another mod's " + what;
	}
}

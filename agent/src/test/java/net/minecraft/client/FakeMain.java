package net.minecraft.client;

/** Loads the client class early without initialising it, as mixins can, and starts the game a second later. */
public class FakeMain {
	public static void main(String[] args) throws Exception {
		Class.forName("net.minecraft.client.Minecraft", false, FakeMain.class.getClassLoader());
		Thread.sleep(1000);
		Minecraft game = new Minecraft();
		game.screen = new Minecraft.TitleScreen();
		System.out.println("init by " + Minecraft.INIT_THREAD);
		org.lwjgl.sdl.SDLMouse.SDL_SetWindowRelativeMouseMode(90, true);
		System.out.println("properties " + System.getProperties().values().stream().allMatch(v -> v instanceof String));
		System.out.println("mouse " + org.lwjgl.sdl.SDLMouse.CALLS);
		if (args.length > 0) {
			game.execute(() -> game.stop());
			Thread.sleep(1500);
		}
		game.run();
		System.out.println("game over");
	}
}

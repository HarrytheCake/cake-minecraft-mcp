package net.minecraft.client;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** A stand-in for the game with the members the 1.20.4 names file expects. */
public class Minecraft implements Executor {
	static final String INIT_THREAD = Thread.currentThread().getName();
	private static Minecraft instance;

	public Object screen;
	public Object level;
	public Object overlay;
	public boolean singleplayer;
	private int idle;
	private volatile boolean running = true;
	private final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();

	public static class TitleScreen {}

	public static class OptionsScreen {}

	/** 26.4.1 */
	public static class GameRenderer {
		public RenderTarget mainRenderTarget() {
			return new RenderTarget("new");
		}
	}

	public final GameRenderer gameRenderer = new GameRenderer();

	/** 1.20.4 */
	public RenderTarget getMainRenderTarget() {
		return new RenderTarget("main");
	}

	/** 1.12.2 */
	public RenderTarget getFramebuffer() {
		return new RenderTarget("old");
	}

	/** 1.12.2 */
	public void addScheduledTask(Runnable task) {
		tasks.add(task);
	}

	public Minecraft() {
		instance = this;
	}

	public static Minecraft getInstance() {
		return instance;
	}

	public Object getOverlay() {
		return overlay;
	}

	public boolean hasSingleplayerServer() {
		return singleplayer;
	}

	public void stop() {
		if (!Thread.currentThread().getName().equals("main")) throw new IllegalStateException("stop on the wrong thread");
		running = false;
	}

	@Override
	public void execute(Runnable task) {
		tasks.add(task);
	}

	/** Not the one the bridge should pick. */
	public void execute(String text) {
		throw new IllegalStateException("wrong overload");
	}

	public void run() throws InterruptedException {
		while (running) {
			Runnable task = tasks.poll(20, TimeUnit.MILLISECONDS);
			if (task != null) task.run();
			// reads its mouse events late and between two tasks, as the game does
			if (org.lwjgl.sdl.SDLEvents.QUEUE.size() == 3 && ++idle > 5) {
				org.lwjgl.sdl.SDLEvents.QUEUE.clear();
				screen = new OptionsScreen();
			}
		}
	}
}

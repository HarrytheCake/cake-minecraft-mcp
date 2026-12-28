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
	private volatile boolean running = true;
	private final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();

	public static class TitleScreen {}

	public static class OptionsScreen {}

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
		}
	}
}

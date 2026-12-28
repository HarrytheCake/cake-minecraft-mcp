package net.minecraft.client;

import com.mojang.blaze3d.platform.Window;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.IntPredicate;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;

/** A stand-in for the game with the members the 1.20.4 names file expects. */
public class Minecraft implements Executor {
	static final String INIT_THREAD = Thread.currentThread().getName();
	private static Minecraft instance;

	public Screen screen;
	public ClientLevel level;
	/** 1.12.2 */
	public Object world;
	/** 1.12.2 */
	public Screen currentScreen;
	public LocalPlayer player;
	public final Options options = new Options();
	private final Window window = new Window();
	public Object overlay;
	public boolean singleplayer;
	/** What the real game does. Off: a test can have no screen at all. */
	public boolean titleWithoutWorld;
	private int idle;
	private volatile boolean running = true;
	private final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();

	/** The keyboard: GLFW's key code → pressed. */
	private static IntPredicate keyboard = key -> false;

	public static class TitleScreen extends Screen {
		public TitleScreen() {
			super("Title");
		}

		@Override
		protected void init() {
			add(new Button(100, 100, 98, 20, "Options...", () -> minecraft.setScreen(new OptionsScreen(this))));
			add(new Button(202, 100, 98, 20, "Quit Game", () -> {})).active = false;
		}

		@Override
		public boolean shouldCloseOnEsc() {
			return false;
		}
	}

	public static class OptionsScreen extends Screen {
		public final Screen parent;

		public OptionsScreen() {
			this(null);
		}

		public OptionsScreen(Screen parent) {
			super("Options");
			this.parent = parent;
		}

		@Override
		public void onClose() {
			minecraft.setScreen(parent);
		}
	}

	public Window getWindow() {
		return window;
	}

	public void setScreen(Screen next) {
		if (!Thread.currentThread().getName().equals("main")) throw new IllegalStateException("setScreen on the wrong thread");
		if (next == null && level == null && titleWithoutWorld) next = new TitleScreen();
		screen = next;
		if (next != null) next.init(this, window.getGuiScaledWidth(), window.getGuiScaledHeight());
	}

	public static void useKeyboard(IntPredicate keyboard) {
		Minecraft.keyboard = keyboard;
	}

	public static boolean isKeyDown(int key) {
		return keyboard.test(key);
	}

	/** What the game does when its input library reports a press: later, because it is running a task already. */
	public void press(double x, double y, int button) {
		execute(() -> {
			if (screen != null && overlay == null) {
				screen.mouseClicked(x * window.getGuiScaledWidth() / window.getScreenWidth(), y * window.getGuiScaledHeight() / window.getScreenHeight(), button);
			}
		});
	}

	private void tick() {
		if (overlay != null || screen != null) return; // so keys do nothing then
		while (options.keyInventory.consumeClick()) setScreen(new InventoryScreen(player));
	}

	/** 26.4.1 */
	public class Gui {
		public void setScreen(Screen next) {
			Minecraft.this.setScreen(next);
		}

		public Screen screen() {
			return screen;
		}

		public Object overlay() {
			return overlay;
		}
	}

	public final Gui gui = new Gui();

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

	/** The folder of the open world. */
	public String worldFolder = "cake-minecraft-mcp";

	public static class LevelAccess {
		private final String id;

		LevelAccess(String id) {
			this.id = id;
		}

		public String getLevelId() {
			return id;
		}
	}

	public class Server {
		protected final LevelAccess storageSource = new LevelAccess(worldFolder);

		/** 1.12.2 */
		public String getFolderName() {
			return worldFolder;
		}
	}

	public Server getSingleplayerServer() {
		return singleplayer ? new Server() : null;
	}

	/** 1.12.2 */
	public Server getIntegratedServer() {
		return getSingleplayerServer();
	}

	/** 1.12.2 */
	public boolean isIntegratedServerRunning() {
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

	/** Forgets what waits, as the game does when it leaves a world. */
	public void dropAllTasks() {
		tasks.clear();
	}

	/** Not the one the bridge should pick. */
	public void execute(String text) {
		throw new IllegalStateException("wrong overload");
	}

	/** For tests: runs the game on a thread of its own until that is interrupted. */
	public Thread start() {
		Thread main = new Thread(() -> {
			try {
				run();
			} catch (InterruptedException e) {
				// test is over
			}
		}, "main");
		main.setDaemon(true);
		main.start();
		return main;
	}

	public void run() throws InterruptedException {
		while (running) {
			Runnable task = tasks.poll(20, TimeUnit.MILLISECONDS);
			if (task != null) task.run();
			tick();
			// reads its mouse events late and between two tasks, as the game does
			if (org.lwjgl.sdl.SDLEvents.QUEUE.size() == 3 && ++idle > 5) {
				org.lwjgl.sdl.SDLEvents.QUEUE.clear();
				setScreen(new OptionsScreen(screen));
			}
		}
	}
}

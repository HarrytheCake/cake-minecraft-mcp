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
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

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
		if (next != null) for (KeyMapping key : options.keyMappings) if (key != null) key.release();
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

	/** Off: a test sets the time itself. */
	public volatile boolean ticking;
	/** What the use key did, one line for each press, and how many ticks it was down. */
	public final java.util.List<String> used = new java.util.concurrent.CopyOnWriteArrayList<>();
	public volatile int useDown;
	/** What the use key opens. */
	public Screen opens;
	/** The game doesn't get to its keys. */
	public volatile boolean ignoresKeys;

	private long lastTick;

	/** As in the game, by the clock and not once for each task. */
	private void tick() {
		if (System.nanoTime() - lastTick < 15_000_000) return;
		lastTick = System.nanoTime();
		if (level != null && ticking) level.time++;
		if (overlay != null || screen != null || ignoresKeys) return; // so keys do nothing then
		while (options.keyInventory.consumeClick()) setScreen(new InventoryScreen(player));
		if (options.keyUse.isDown()) useDown++;
		while (options.keyUse.consumeClick()) {
			used.add(where(hitResult) + (options.keyShift.isDown() ? " sneaking" : "") + " @" + (level.time - turned));
			if (opens != null) setScreen(opens);
		}
	}

	private static String where(HitResult hit) {
		return hit instanceof BlockHitResult ? ((BlockHitResult) hit).getBlockPos() + " " + ((BlockHitResult) hit).getDirection() : hit.getType().toString();
	}

	public HitResult hitResult = new BlockHitResult(new BlockPos(0, 0, 0), null);
	/** In front of everything, if there is one. */
	public Entity entityInSight;
	private long turned;
	private float lastYaw;
	private float lastPitch;

	/** What the game does before it draws a frame. */
	private void look() {
		if (player.getYRot() != lastYaw || player.getXRot() != lastPitch) turned = level.time;
		lastYaw = player.getYRot();
		lastPitch = player.getXRot();
		if (entityInSight != null) {
			hitResult = new EntityHitResult(entityInSight);
			return;
		}
		double yaw = Math.toRadians(player.getYRot());
		double pitch = Math.toRadians(player.getXRot());
		double[] way = {-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch)};
		double[] eye = {player.getX(), player.getEyeY(), player.getZ()};
		BlockPos last = pos(eye, way, 0);
		for (double far = 0; far < 4.5; far += 0.001) {
			BlockPos at = pos(eye, way, far);
			if (level.blocks.containsKey(at)) {
				Direction side = at.getX() != last.getX() ? at.getX() > last.getX() ? Direction.WEST : Direction.EAST
						: at.getY() != last.getY() ? at.getY() > last.getY() ? Direction.DOWN : Direction.UP
						: at.getZ() > last.getZ() ? Direction.NORTH : Direction.SOUTH;
				hitResult = new BlockHitResult(at, side);
				return;
			}
			last = at;
		}
		hitResult = new BlockHitResult(last, null);
	}

	private static BlockPos pos(double[] eye, double[] way, double far) {
		return new BlockPos((int) Math.floor(eye[0] + way[0] * far), (int) Math.floor(eye[1] + way[1] * far), (int) Math.floor(eye[2] + way[2] * far));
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
	private void pick(float partialTick) {
		gameRenderer.pick(partialTick);
	}

	public class GameRenderer {
		/** 26.4.1 */
		public RenderTarget mainRenderTarget() {
			return new RenderTarget("new");
		}

		public void pick(float partialTick) {
			if (partialTick != 1) throw new IllegalStateException("between two ticks the player still turns");
			look();
		}
	}

	public final GameRenderer gameRenderer = new GameRenderer();

	/** 1.20.4 */
	public RenderTarget getMainRenderTarget() {
		return new RenderTarget("main");
	}

	/** The worlds opened with a call, and how. */
	public final java.util.List<String> opened = new java.util.concurrent.CopyOnWriteArrayList<>();

	/** 1.16.5 */
	public void loadLevel(String name) {
		opened.add(name);
	}

	/** 1.19.2 */
	public class WorldOpenFlows {
		public void loadLevel(Screen last, String name) {
			opened.add(name + " after " + last.getClass().getSimpleName());
		}
	}

	/** 1.19.2 */
	public WorldOpenFlows createWorldOpenFlows() {
		return new WorldOpenFlows();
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

	public class Server extends MinecraftServer {
		protected final LevelAccess storageSource = new LevelAccess(worldFolder);

		/** 1.12.2 */
		public String getFolderName() {
			return worldFolder;
		}
	}

	private Server server;

	public Server getSingleplayerServer() {
		if (server == null || !server.storageSource.getLevelId().equals(worldFolder)) server = new Server();
		return singleplayer ? server : null;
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

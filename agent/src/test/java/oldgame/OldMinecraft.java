package oldgame;

import example.mod.Machine;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.World;

/** A stand-in for Minecraft 1.12.2 with the members its names file expects. */
public class OldMinecraft {
	public class EntityPlayerSP extends Entity {
		public void sendChatMessage(String message) {
			sent.add(message);
		}
	}

	public static class GameSettings {
		public final KeyBinding inventory = new KeyBinding("key.inventory");
		public final KeyBinding use = new KeyBinding("key.use");
		public final KeyBinding sneak = new KeyBinding("key.sneak");
		public KeyBinding[] keyBindings = {inventory, use, sneak};
	}

	public class EntityRenderer {
		/** The chest at 0 65 3 is in sight between these angles. */
		public void getMouseOver(float partialTicks) {
			boolean chest = Math.abs(player.rotationYaw % 360) < 8 && Math.abs(player.rotationPitch) < 8;
			objectMouseOver = chest ? new RayTraceResult(RayTraceResult.Type.BLOCK, new BlockPos(0, 65, 3), null)
					: cow ? new RayTraceResult(RayTraceResult.Type.ENTITY, null, new Entity()) : new RayTraceResult(RayTraceResult.Type.MISS, new BlockPos(1, 2, 3), null);
		}
	}

	/** The server of the open world. */
	public class IntegratedServer extends MinecraftServer {
		public final World world = new World(new Machine());

		public String getFolderName() {
			return "cake-minecraft-mcp";
		}

		public World getWorld(int dimension) {
			return dimension == 0 ? world : null;
		}

		@Override
		protected Object oldPlayer(UUID id) {
			EntityPlayerSP mine = OldMinecraft.this.player;
			return mine != null && id.equals(mine.getUniqueID()) ? mine : null;
		}
	}

	public final List<String> sent = new CopyOnWriteArrayList<>();
	public final List<String> used = new CopyOnWriteArrayList<>();
	public final List<String> opened = new CopyOnWriteArrayList<>();
	public GuiScreen currentScreen;
	public World world;
	public EntityPlayerSP player;
	public final GameSettings gameSettings = new GameSettings();
	public final EntityRenderer entityRenderer = new EntityRenderer();
	public RayTraceResult objectMouseOver;
	public boolean cow;
	private IntegratedServer server;
	private long lastTick;
	private final BlockingQueue<Runnable> tasks = new LinkedBlockingQueue<>();

	public void openWorld() {
		world = new World(null);
		player = new EntityPlayerSP();
		server = new IntegratedServer();
	}

	/** Holds up the main thread while the world loads, as in the game. Null: the world has settings of its own. */
	public void launchIntegratedServer(String folder, String name, World settings) throws InterruptedException {
		Thread.sleep(1200);
		opened.add(folder + " as " + name + " with " + settings);
		openWorld();
	}

	public boolean isIntegratedServerRunning() {
		return server != null;
	}

	public void closeWorld() {
		world = null;
		player = null;
		server = null;
		currentScreen = new GuiMainMenu();
	}

	public IntegratedServer getIntegratedServer() {
		return server;
	}

	private final Object queue = new Object();

	/** As in the game: at once on the main thread. From another one, it waits until the task that runs now is done. */
	public void addScheduledTask(Runnable work) {
		if (Thread.currentThread().getName().equals("main")) {
			work.run();
			return;
		}
		synchronized (queue) {
			tasks.add(work);
		}
	}

	public void displayGuiScreen(GuiScreen next) {
		if (next == null && world == null) next = new GuiMainMenu();
		if (next != null) next.mc = this;
		currentScreen = next;
	}

	public Thread start() {
		Thread main = new Thread(() -> {
			try {
				while (true) {
					Runnable task = tasks.poll(10, TimeUnit.MILLISECONDS);
					if (task != null) {
						synchronized (queue) {
							task.run();
						}
					}
					if (System.nanoTime() - lastTick > 15_000_000) tick();
				}
			} catch (InterruptedException e) {
				// test is over
			}
		}, "main");
		main.setDaemon(true);
		main.start();
		return main;
	}

	private void tick() {
		lastTick = System.nanoTime();
		if (world != null) world.time++;
		if (currentScreen != null) return;
		while (gameSettings.inventory.isPressed()) displayGuiScreen(new net.minecraft.client.gui.inventory.GuiContainer());
		while (gameSettings.use.isPressed()) used.add(objectMouseOver.typeOfHit + (gameSettings.sneak.pressed ? " sneaking" : ""));
	}
}

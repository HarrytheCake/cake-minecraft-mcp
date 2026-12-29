package net.minecraft.server;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

/** The game's own server, with a thread, a level and a player of its own. */
public class MinecraftServer {
	public final Level level = new ClientLevel();
	public final Entity player = new LocalPlayer();
	private final ExecutorService thread = Executors.newSingleThreadExecutor(work -> {
		Thread t = new Thread(work, "Server thread");
		t.setDaemon(true);
		return t;
	});

	public class PlayerList {
		public Entity getPlayer(UUID id) {
			return id.equals(player.getUUID()) ? player : null;
		}

		/** 1.12.2's name. */
		public Object getPlayerByUUID(UUID id) {
			return oldPlayer(id);
		}
	}

	protected Object oldPlayer(UUID id) {
		return null;
	}

	private final Object queue = new Object();

	/** 1.12.2's names. Its lock is held while a task runs, so whoever hands one in waits for it. */
	public void addScheduledTask(Runnable work) {
		synchronized (queue) {
			execute(() -> {
				synchronized (queue) {
					work.run();
				}
			});
		}
	}

	public Object getWorld(int dimension) {
		return null;
	}

	public PlayerList getPlayerList() {
		return new PlayerList();
	}

	public Level getLevel(ResourceKey<Level> dimension) {
		return dimension.equals(level.dimension()) ? level : null;
	}

	public void execute(Runnable work) {
		thread.execute(work);
	}
}

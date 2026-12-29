package io.github.harrythecake.cakeminecraftmcp.game;

import io.github.harrythecake.cakeminecraftmcp.core.BridgeError;
import io.github.harrythecake.cakeminecraftmcp.core.Log;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Hands work to a thread of the game from a thread of its own, in order. On 1.12 handing over waits until the task that runs
 * now is done, and a request must not wait longer than its time limit.
 */
final class HandOver {
	private final ExecutorService thread = Executors.newSingleThreadExecutor(work -> {
		Thread one = new Thread(work, "cake-minecraft-mcp hand-over");
		one.setDaemon(true);
		return one;
	});

	void later(Runnable give) {
		thread.execute(() -> {
			try {
				give.run();
			} catch (RuntimeException | LinkageError e) {
				Log.line("the game didn't take some work: " + e);
			}
		});
	}

	/**
	 * Waits for the task. What isn't done in time is cancelled. If the game may forget the task, it's handed in again after
	 * repeatMs; a FutureTask runs only the first time.
	 */
	<T> T run(FutureTask<T> task, Callable<?> give, long limitMs, long repeatMs) throws ExecutionException, TimeoutException {
		long end = System.nanoTime() + limitMs * 1_000_000;
		Future<?> given = null;
		try {
			while (true) {
				if (given == null || given.isDone()) given = thread.submit(give);
				long leftMs = Math.max(0, (end - System.nanoTime()) / 1_000_000);
				try {
					return task.get(Math.min(repeatMs, leftMs), TimeUnit.MILLISECONDS);
				} catch (TimeoutException e) {
					if (given.isDone()) given.get(); // throws if the game refused the task
					if (leftMs > repeatMs) continue;
					task.cancel(false);
					throw e;
				}
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new BridgeError("GAME_NOT_RESPONDING", "The bridge is closing.");
		}
	}
}

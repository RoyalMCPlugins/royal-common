package com.mystipixel.royalcommon.storage;

import java.time.Duration;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;

/**
 * Where database results come back to when losing one would lose money or items: a queue the next server tick
 * runs. Unlike {@link MainThread#bukkit}, nothing is dropped once the plugin is disabling; {@link #finish} runs
 * what is left on the calling thread, so a refund or payout still reaches the player during a shutdown.
 *
 * <pre>{@code
 * MainQueue main = MainQueue.bukkit(plugin);
 * DbExecutor db = new DbExecutor("RoyalBank", main, getLogger());
 * // onDisable, after new actions are refused:
 * main.finish(db, Duration.ofSeconds(10));
 * database.close();
 * }</pre>
 *
 * A tick that is cancelled before it runs, as an eco plugin's reload does, is scheduled again within about a
 * second, so while the plugin is enabled its results can be late but do not get stuck.
 *
 * <p>A task that throws is logged and the rest still run. Work that is still running in the database when
 * {@code finish} gives up can commit afterwards with nobody left to hand its result to; that is logged as SEVERE
 * so staff can put it right. On MySQL, give {@code finish} longer than {@code lock-wait-seconds}.
 */
public final class MainQueue implements MainThread {

    private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    // the tick that is due to run the queue; null when none is
    private final AtomicReference<Object> pending = new AtomicReference<>();
    private final Consumer<Runnable> nextTick;
    private final BooleanSupplier active;
    private final Logger logger;
    // guarded by tasks; set once finish() has run the last task
    private boolean finished;

    // how long a scheduled tick may take before the queue schedules another
    private static final long RECHECK_MILLIS = 1000;

    // how long finish() waits past its timeout for the interrupted statement to end, so its outcome is known
    private static final Duration STOP_GRACE = Duration.ofSeconds(2);

    /**
     * @param nextTick schedules a runnable on the main thread; called from any thread. It may do nothing, and then {@link #drain} or
     *                 {@link #finish} runs the queue
     */
    public MainQueue(Consumer<Runnable> nextTick, Logger logger) {
        this(nextTick, () -> true, logger);
    }

    // active: whether nextTick can do anything now; without it a disabled plugin would be re-checked for good
    MainQueue(Consumer<Runnable> nextTick, BooleanSupplier active, Logger logger) {
        this.nextTick = nextTick;
        this.active = active;
        this.logger = logger;
    }

    public static MainQueue bukkit(Plugin plugin) {
        return new MainQueue(task -> {
            if (plugin.isEnabled()) {
                try {
                    plugin.getServer().getScheduler().runTask(plugin, task);
                } catch (IllegalPluginAccessException disabling) {
                    // the plugin was disabled between the check and the call; the task stays queued
                    // and finish() runs it
                }
            }
        }, plugin::isEnabled, plugin.getLogger());
    }

    @Override
    public void execute(Runnable task) {
        synchronized (tasks) {
            if (finished) {
                logger.log(Level.SEVERE, "A database result arrived after shutdown had finished, so the step that"
                        + " follows it (a payout, a refund, a returned item) did not run. Check the database task"
                        + " reported as unfinished above.", new IllegalStateException("late result"));
                return;
            }
            tasks.add(task);
        }
        schedule();
    }

    // A scheduled tick can be cancelled without a word: eco cancels all of its plugin's tasks on every reload,
    // including the one it does at the end of startup. So each tick is checked on a moment later. When it was
    // only late, both run and the second finds an empty queue.
    private void schedule() {
        Object tick = new Object();
        if (!pending.compareAndSet(null, tick)) {
            return;
        }
        CompletableFuture.delayedExecutor(RECHECK_MILLIS, TimeUnit.MILLISECONDS).execute(() -> {
            if (pending.compareAndSet(tick, null) && !tasks.isEmpty() && active.getAsBoolean()) {
                schedule();
            }
        });
        nextTick.accept(() -> {
            pending.compareAndSet(tick, null);
            drain();
        });
    }

    /**
     * Runs everything queued, including what those tasks queue. A task that throws is logged and does not stop
     * the others. True when anything ran. Main thread only.
     */
    public boolean drain() {
        boolean ran = false;
        Runnable task;
        while ((task = tasks.poll()) != null) {
            ran = true;
            try {
                task.run();
            } catch (Exception | Error e) {
                logger.log(Level.SEVERE, "A step after a database task failed", e);
            }
        }
        return ran;
    }

    /**
     * For {@code onDisable}, after new actions are refused: lets queued database work and the main-thread
     * steps that follow it (a refund, a payout, the second transaction that puts something back) run to the
     * end, then shuts the database thread down. Gives up waiting after timeout (plus up to two seconds for the
     * interrupted statement to end); the report lists what was left. Never throws because of a task.
     */
    public DbExecutor.ShutdownReport finish(DbExecutor db, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        do {
            long left = deadline - System.nanoTime();
            if (left <= 0 || !waitForDb(db, left)) {
                break;
            }
        } while (drain());
        DbExecutor.ShutdownReport report = db.shutdown(Duration.ofNanos(Math.max(0L, deadline - System.nanoTime())));
        if (!report.drained()) {
            db.awaitStopped(STOP_GRACE);
        }
        while (true) {
            drain();
            synchronized (tasks) {
                if (tasks.isEmpty()) {
                    finished = true;
                    return report;
                }
            }
        }
    }

    // the database thread runs in order, so once this marker has run everything submitted before it has too
    private static boolean waitForDb(DbExecutor db, long nanos) {
        try {
            db.submit("finish queued work", () -> null).get(nanos, TimeUnit.NANOSECONDS);
            return true;
        } catch (TimeoutException | ExecutionException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}

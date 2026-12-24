package com.mystipixel.royalcommon.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;

class MainQueueTest {

    private static final Logger LOGGER = Logger.getLogger("MainQueueTest");

    @Test
    void runsOnTheNextTickAndSchedulesOnce() {
        List<Runnable> ticks = new ArrayList<>();
        MainQueue queue = new MainQueue(ticks::add, LOGGER);
        List<String> ran = new ArrayList<>();
        queue.execute(() -> ran.add("a"));
        queue.execute(() -> ran.add("b"));
        assertEquals(1, ticks.size(), "one scheduler task for the whole batch");
        assertTrue(ran.isEmpty());

        ticks.remove(0).run();
        assertEquals(List.of("a", "b"), ran);

        queue.execute(() -> ran.add("c"));
        assertEquals(1, ticks.size(), "scheduled again after the first tick ran");
    }

    // a plugin that is disabling: the scheduler takes nothing, as MainQueue.bukkit does then
    @Test
    void finishRunsWhatAShutdownWouldHaveDropped() {
        MainQueue queue = new MainQueue(task -> { }, LOGGER);
        DbExecutor db = new DbExecutor("Test", queue, LOGGER);
        List<String> steps = new CopyOnWriteArrayList<>();

        // take the money in the database, pay the purse on the main thread, then log it in the database again
        db.submit("withdraw", () -> {
            steps.add("db: taken from bank");
            return 50;
        }).thenAcceptAsync(amount -> {
            steps.add("main: paid " + amount);
            db.submit("log", () -> steps.add("db: logged")).thenRunAsync(() -> steps.add("main: told player"), queue);
        }, queue);

        DbExecutor.ShutdownReport report = queue.finish(db, Duration.ofSeconds(5));
        assertTrue(report.drained());
        assertEquals(List.of("db: taken from bank", "main: paid 50", "db: logged", "main: told player"), steps);
    }

    @Test
    void finishGivesUpAfterTheTimeoutAndReportsWhatWasLeft() throws Exception {
        MainQueue queue = new MainQueue(task -> { }, LOGGER);
        DbExecutor db = new DbExecutor("Test", queue, LOGGER);
        CountDownLatch never = new CountDownLatch(1);
        db.submit("stuck", () -> {
            never.await();
            return null;
        });
        long start = System.nanoTime();
        DbExecutor.ShutdownReport report = queue.finish(db, Duration.ofMillis(300));
        assertFalse(report.drained());
        assertTrue(report.leftOver().contains("stuck"), report.leftOver().toString());
        assertTrue(System.nanoTime() - start < Duration.ofSeconds(3).toNanos());
    }

    @Test
    void aTaskThatThrowsDoesNotStopTheRefundBehindIt() {
        MainQueue queue = new MainQueue(task -> { }, LOGGER);
        DbExecutor db = new DbExecutor("Test", queue, LOGGER);
        List<String> ran = new ArrayList<>();
        queue.execute(() -> {
            throw new IllegalStateException("a callback failed");
        });
        queue.execute(() -> ran.add("refund"));
        assertTrue(queue.finish(db, Duration.ofSeconds(5)).drained());
        assertEquals(List.of("refund"), ran);
        assertTrue(db.submit("after", () -> 1).isCompletedExceptionally(), "the database thread was still shut down");
    }

    @Test
    void aWithdrawalThatCommitsJustAfterTheTimeoutIsStillPaidOut() {
        MainQueue queue = new MainQueue(task -> { }, LOGGER);
        DbExecutor db = new DbExecutor("Test", queue, LOGGER);
        List<String> paid = new ArrayList<>();
        db.submit("withdraw", () -> {
            long end = System.nanoTime() + Duration.ofMillis(700).toNanos();
            while (System.nanoTime() < end) {
                Thread.onSpinWait();   // a driver that ignores the interrupt
            }
            return 50;
        }).thenAcceptAsync(amount -> paid.add("paid " + amount), queue);
        assertFalse(queue.finish(db, Duration.ofMillis(200)).drained());
        assertEquals(List.of("paid 50"), paid);
    }

    @Test
    void aResultAfterFinishIsReportedInsteadOfVanishing() {
        List<String> logged = new CopyOnWriteArrayList<>();
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setFilter(record -> {
            logged.add(record.getMessage());
            return false;
        });
        MainQueue queue = new MainQueue(task -> { }, logger);
        queue.finish(new DbExecutor("Test", queue, logger), Duration.ofSeconds(1));
        assertTrue(logged.isEmpty(), logged.toString());
        queue.execute(() -> { });
        assertEquals(1, logged.size());
        assertFalse(queue.drain(), "nothing runs off the main thread after the shutdown");
    }

    // eco cancels every scheduler task of its plugin on a reload, and reloads once at the end of each startup
    @Test
    void aCancelledTickIsScheduledAgainWithoutANewResult() throws Exception {
        BlockingQueue<Runnable> ticks = new LinkedBlockingQueue<>();
        MainQueue queue = new MainQueue(ticks::add, LOGGER);
        List<String> ran = new ArrayList<>();
        queue.execute(() -> ran.add("payout"));
        assertNotNull(ticks.poll(), "scheduled, then cancelled by the reload: it never runs");

        Runnable again = ticks.poll(5, TimeUnit.SECONDS);
        assertNotNull(again, "the payout is stuck");
        again.run();
        assertEquals(List.of("payout"), ran);

        queue.execute(() -> ran.add("next"));
        Runnable next = ticks.poll(5, TimeUnit.SECONDS);
        assertNotNull(next);
        next.run();
        assertEquals(List.of("payout", "next"), ran);
        assertNull(ticks.poll(1500, TimeUnit.MILLISECONDS), "no more ticks once the queue is empty");
    }

    // a server that froze for longer than the re-check: the first tick was only late, not cancelled
    @Test
    void aLateTickDoesNotRunATaskTwice() throws Exception {
        BlockingQueue<Runnable> ticks = new LinkedBlockingQueue<>();
        MainQueue queue = new MainQueue(ticks::add, LOGGER);
        List<String> ran = new ArrayList<>();
        queue.execute(() -> ran.add("payout"));
        Runnable late = ticks.poll();
        Runnable again = ticks.poll(5, TimeUnit.SECONDS);
        assertNotNull(again);
        late.run();
        again.run();
        assertEquals(List.of("payout"), ran);
    }

    @Test
    void aDisabledPluginIsNotRecheckedButItsResultsStillRunInFinish() throws Exception {
        BlockingQueue<Runnable> ticks = new LinkedBlockingQueue<>();
        MainQueue queue = new MainQueue(ticks::add, () -> false, LOGGER);
        List<String> ran = new ArrayList<>();
        queue.execute(() -> ran.add("payout"));
        assertNotNull(ticks.poll());
        assertNull(ticks.poll(1500, TimeUnit.MILLISECONDS));
        queue.finish(new DbExecutor("Test", queue, LOGGER), Duration.ofSeconds(1));
        assertEquals(List.of("payout"), ran);
    }
}

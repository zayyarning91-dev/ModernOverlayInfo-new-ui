package com.modern.overlayinfo.newui;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded executors for ALL background work (Phase 3 / audit
 * findings 5, 14, 30). No raw `new Thread` anywhere in the app:
 *
 *  - ROOT_SHELL: 1 thread. Root (su) checks/fetches and Shizuku
 *    transact fetches are serialized, so concurrent su processes
 *    and overlapping precise fetches cannot happen. Queue is
 *    bounded; callers coalesce via Precise's generation/queue
 *    state before submitting, so rejection should not occur in
 *    practice and is reported to the caller when it does.
 *  - WATCHDOG: 1 scheduled thread for su/sh process timeouts.
 *    Separate from ROOT_SHELL because a watchdog must fire while
 *    the root/shell thread is blocked reading process output.
 *  - LYRICS: 2 threads, bounded queue. Rapid song skipping can no
 *    longer spawn unbounded fetch chains; excess work is rejected
 *    and the caller clears its in-flight state / reports busy.
 *  - DISK: 1 thread, serialized DebugLog flushes (writes can never
 *    interleave or race each other).
 *  - IO: 2 threads for misc off-main work (Phase 5): settings
 *    import/export file IO + validation, CPU/StatFs sampling,
 *    UsageStats/PackageManager lookups. Callers coalesce with
 *    single-flight flags / caches, so the bounded queue is ample.
 *
 * Threads are daemon, named, and core threads time out after 30s
 * idle so an idle app holds no permanent worker threads.
 * Pure java.util.concurrent: JVM-testable.
 */
final class Exec {
    private Exec() {}

    static final int ROOT_SHELL_QUEUE = 8;
    static final int LYRICS_THREADS = 2;
    static final int LYRICS_QUEUE = 8;
    static final int DISK_QUEUE = 16;
    static final int IO_THREADS = 2;
    static final int IO_QUEUE = 8;
    static final int NETWORK_QUEUE = 4;

    private static ThreadFactory factory(final String name) {
        final AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, name + "-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    private static ThreadPoolExecutor pool(int threads, int queue,
                                           String name) {
        ThreadPoolExecutor e = new ThreadPoolExecutor(
                threads, threads, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queue), factory(name),
                new ThreadPoolExecutor.AbortPolicy());
        e.allowCoreThreadTimeOut(true);
        return e;
    }

    private static final ThreadPoolExecutor ROOT_SHELL =
            pool(1, ROOT_SHELL_QUEUE, "moi-root-shell");
    private static final ThreadPoolExecutor LYRICS =
            pool(LYRICS_THREADS, LYRICS_QUEUE, "moi-lyrics");
    private static final ThreadPoolExecutor DISK =
            pool(1, DISK_QUEUE, "moi-disk");
    private static final ThreadPoolExecutor IO =
            pool(IO_THREADS, IO_QUEUE, "moi-io");
    // Broadcast HTTP only: a slow news fetch chain can never
    // starve IO (CPU/storage/Shizuku/usage) work.
    private static final ThreadPoolExecutor NETWORK =
            pool(1, NETWORK_QUEUE, "moi-network");
    private static final ScheduledThreadPoolExecutor WATCHDOG =
            new ScheduledThreadPoolExecutor(1, factory("moi-watchdog"));
    static {
        WATCHDOG.setRemoveOnCancelPolicy(true);
        WATCHDOG.allowCoreThreadTimeOut(true);
    }

    /** Submit, returning false instead of throwing when the bounded
     *  queue is full, so callers can clear in-flight state. */
    // Rejected-task counters per pool (debug export only;
    // increment is allocation-free on the rejection path).
    private static final AtomicLong REJ_ROOT = new AtomicLong();
    private static final AtomicLong REJ_LYRICS = new AtomicLong();
    private static final AtomicLong REJ_DISK = new AtomicLong();
    private static final AtomicLong REJ_IO = new AtomicLong();
    private static final AtomicLong REJ_NETWORK = new AtomicLong();
    private static final AtomicLong REJ_WATCHDOG = new AtomicLong();

    private static boolean submit(ExecutorService e, Runnable r,
                                  AtomicLong rejected) {
        if (r == null) return false;
        try { e.execute(r); return true; }
        catch (RejectedExecutionException ex) {
            rejected.incrementAndGet();
            return false;
        }
    }

    /** Serialized root/shell work (su, Shizuku transact, root
     *  request/auto-check). */
    static boolean rootShell(Runnable r) {
        return submit(ROOT_SHELL, r, REJ_ROOT);
    }

    /** Bounded lyrics work (auto fetch, manual, apply, cycle, test). */
    static boolean lyrics(Runnable r) {
        return submit(LYRICS, r, REJ_LYRICS);
    }

    /** Serialized disk work (DebugLog flush). */
    static boolean disk(Runnable r) {
        return submit(DISK, r, REJ_DISK);
    }

    /** Misc off-main IO (import/export, CPU/StatFs, usage/package). */
    static boolean io(Runnable r) { return submit(IO, r, REJ_IO); }

    /** Serialized Broadcast HTTP fetches (weather/news/holidays). */
    static boolean network(Runnable r) {
        return submit(NETWORK, r, REJ_NETWORK);
    }

    /** One-shot process watchdog. Cancel the future when the
     *  process finishes normally. */
    static ScheduledFuture<?> watchdog(Runnable r, long delayMs) {
        try {
            return WATCHDOG.schedule(r, Math.max(0, delayMs),
                    TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ex) {
            REJ_WATCHDOG.incrementAndGet();
            return null;
        }
    }

    private static String poolLine(String name,
            ThreadPoolExecutor e, AtomicLong rejected) {
        return name + " active=" + e.getActiveCount()
                + " poolSize=" + e.getPoolSize()
                + " queueSize=" + e.getQueue().size()
                + " completed=" + e.getCompletedTaskCount()
                + " rejected=" + rejected.get();
    }
    /** Export-time queue health, one line per pool. */
    static String healthSummary() {
        return poolLine("ROOT_SHELL", ROOT_SHELL, REJ_ROOT) + "\n"
                + poolLine("LYRICS", LYRICS, REJ_LYRICS) + "\n"
                + poolLine("DISK", DISK, REJ_DISK) + "\n"
                + poolLine("IO", IO, REJ_IO) + "\n"
                + poolLine("NETWORK", NETWORK, REJ_NETWORK) + "\n"
                + poolLine("WATCHDOG", WATCHDOG, REJ_WATCHDOG);
    }
    static void resetRejected() {
        REJ_ROOT.set(0); REJ_LYRICS.set(0); REJ_DISK.set(0);
        REJ_IO.set(0); REJ_NETWORK.set(0); REJ_WATCHDOG.set(0);
    }

    // Test/inspection hooks.
    static int rootShellQueueSize() { return ROOT_SHELL.getQueue().size(); }
    static int lyricsQueueSize() { return LYRICS.getQueue().size(); }
    static int diskQueueSize() { return DISK.getQueue().size(); }
    static int lyricsPoolSize() { return LYRICS.getMaximumPoolSize(); }
    static int rootShellPoolSize() {
        return ROOT_SHELL.getMaximumPoolSize();
    }
    static int diskPoolSize() { return DISK.getMaximumPoolSize(); }
    static int ioPoolSize() { return IO.getMaximumPoolSize(); }
    static int ioQueueSize() { return IO.getQueue().size(); }
    static int networkPoolSize() { return NETWORK.getMaximumPoolSize(); }
    static int networkQueueSize() { return NETWORK.getQueue().size(); }
}

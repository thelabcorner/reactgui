package dev.reactgui.store;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Deterministic, single-threaded {@link TickScheduler} for tests and fakes.
 * The fake clock only advances when {@link #tick()} or {@link #advanceMillis}
 * is called; {@link #schedule} means "due at the next tick boundary"
 * (now + 50 ms), matching the entity scheduler's &ge;1-tick delay.
 *
 * <p>{@link #isOwnerThread()} is controlled by {@link #setOwnerThread} so
 * tests can exercise both sides of the urgent-flush guard.
 */
public final class ManualTickScheduler implements TickScheduler {

    public static final long TICK_MILLIS = 50L;

    private static final class Task {
        final long dueMillis;
        final long seq;
        final Runnable task;
        final Runnable retired;
        final AtomicBoolean cancelled = new AtomicBoolean();

        Task(long dueMillis, long seq, Runnable task, Runnable retired) {
            this.dueMillis = dueMillis;
            this.seq = seq;
            this.task = task;
            this.retired = retired;
        }
    }

    private final PriorityQueue<Task> queue =
            new PriorityQueue<>(Comparator.comparingLong((Task t) -> t.dueMillis).thenComparingLong(t -> t.seq));
    private long nowMillis;
    private long nextSeq;
    private boolean ownerThread = true;
    private boolean retired;

    @Override
    public synchronized Handle schedule(Runnable task, Runnable retired) {
        Objects.requireNonNull(task, "task");
        if (this.retired) {
            runRetired(retired); // already gone: retired fires now, exactly once (here)
            return () -> { };
        }
        Task t = new Task(nowMillis + TICK_MILLIS, nextSeq++, task, retired);
        queue.add(t);
        return () -> t.cancelled.set(true);
    }

    @Override
    public synchronized Handle scheduleDelayed(Runnable task, Runnable retired, long delayMillis) {
        Objects.requireNonNull(task, "task");
        if (this.retired) {
            runRetired(retired);
            return () -> { };
        }
        Task t = new Task(nowMillis + Math.max(0L, delayMillis), nextSeq++, task, retired);
        queue.add(t);
        return () -> t.cancelled.set(true);
    }

    @Override
    public boolean isOwnerThread() {
        return ownerThread;
    }

    public void setOwnerThread(boolean ownerThread) {
        this.ownerThread = ownerThread;
    }

    @Override
    public synchronized long nowMillis() {
        return nowMillis;
    }

    public synchronized boolean isRetired() {
        return retired;
    }

    /** Advance one tick (50 ms) and run every task due by then, in schedule order. */
    public int tick() {
        return advanceMillis(TICK_MILLIS);
    }

    /** Advance the fake clock and run all tasks that become due. Returns tasks run. */
    public int advanceMillis(long millis) {
        if (millis < 0) throw new IllegalArgumentException("millis < 0");
        List<Task> due = new ArrayList<>();
        synchronized (this) {
            nowMillis += millis;
            Task head;
            while ((head = queue.peek()) != null && head.dueMillis <= nowMillis) {
                queue.poll();
                if (!head.cancelled.get()) due.add(head);
            }
        }
        // Run outside the lock: tasks may schedule new work (due next tick at earliest).
        for (Task t : due) t.task.run();
        return due.size();
    }

    /** Tick until no pending (non-cancelled) tasks remain; bounded by {@code maxTicks}. */
    public int runUntilIdle(int maxTicks) {
        int total = 0;
        for (int i = 0; i < maxTicks && pendingCount() > 0; i++) total += tick();
        return total;
    }

    /** Pending, non-cancelled task count. */
    public synchronized int pendingCount() {
        int n = 0;
        for (Task t : queue) if (!t.cancelled.get()) n++;
        return n;
    }

    /**
     * Simulate the owner disappearing: pending tasks never run; their
     * {@code retired} callbacks fire instead (each exactly once), in schedule
     * order, on the caller thread. Later schedules invoke retired immediately.
     */
    public void retire() {
        List<Runnable> callbacks = new ArrayList<>();
        synchronized (this) {
            if (retired) return;
            retired = true;
            Task t;
            while ((t = queue.poll()) != null) {
                if (!t.cancelled.get() && t.retired != null) callbacks.add(t.retired);
            }
        }
        for (Runnable r : callbacks) r.run();
    }

    private void runRetired(Runnable retired) {
        if (retired != null) retired.run();
    }
}

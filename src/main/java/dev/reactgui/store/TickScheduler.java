package dev.reactgui.store;

/**
 * Tick scheduler abstraction for coalesced flushes (contracts/api-v1 §8).
 * Production implementations run tasks on the owner entity's thread via the
 * Paper {@code EntityScheduler} (delay &ge; 1 tick); tests use
 * {@link ManualTickScheduler} for deterministic tick advancement.
 *
 * <p>Contract for implementations:
 * <ul>
 *   <li>{@link #schedule} runs the task on the owner's next tick — never
 *       synchronously on the scheduling thread.</li>
 *   <li>{@code retired} runs exactly once, instead of the task, if the owner
 *       is gone before the task fires. If the owner is already gone at
 *       schedule time, implementations invoke {@code retired} (on the caller
 *       thread, before returning) and return a no-op handle — retired
 *       callbacks must therefore be cheap, thread-safe flag work only.</li>
 *   <li>{@code retired} may be null (no cleanup needed).</li>
 *   <li>{@link #schedule} and {@link #scheduleDelayed} are safe to call from
 *       any thread; they plus the store's dirty flag are the only off-thread
 *       GUI effects allowed (contracts/api-v1 §8).</li>
 * </ul>
 */
public interface TickScheduler {

    @FunctionalInterface
    interface Handle {
        void cancel();
    }

    /** Schedule {@code task} for the owner's next tick. */
    Handle schedule(Runnable task, Runnable retired);

    /** Schedule {@code task} after at least {@code delayMillis} (throttled lane). */
    Handle scheduleDelayed(Runnable task, Runnable retired, long delayMillis);

    /** True iff the calling thread is the owner's entity thread. */
    boolean isOwnerThread();

    /** Millisecond clock for throttle accounting (same clock as delays). */
    default long nowMillis() {
        return System.currentTimeMillis();
    }
}

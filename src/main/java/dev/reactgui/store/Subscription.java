package dev.reactgui.store;

import java.util.Optional;

/**
 * A live subscription from an {@link ObservableStore} to one slice selector
 * (contracts/api-v1 §1). Two flavours share this type:
 * <ul>
 *   <li><b>Marking</b> subscriptions ({@code subscribe(sel, eq, onDirty)}):
 *       the {@code onDirty} Runnable fires at publish-marking time when the
 *       slice changes; consumers read {@link #latest()} at their own flush.</li>
 *   <li><b>Delivery</b> subscriptions
 *       ({@code subscribe(sel, eq, scheduler, onPatch)}): the patch consumer
 *       receives the latest slice once per coalesced flush. The first flush
 *       is scheduled at subscribe time, so a late subscriber immediately
 *       receives the current state on the next tick (AC2).</li>
 * </ul>
 * Closing is idempotent, cancels any pending flush, and unregisters from the
 * store. Sessions own the lifecycle: bind at screen open, close at dispose
 * (contracts/api-v1 §4) — the store keeps no parallel viewer registry; the
 * session map remains the single source of truth.
 */
public interface Subscription<S, T> extends AutoCloseable {
    /** Evaluate this subscription's selector against an explicit snapshot. */
    T select(S snapshot);

    /** Evaluate the selector against the store's current snapshot (single capture). */
    T latest();

    /** Last slice actually delivered to the patch consumer (delivery subscriptions). */
    Optional<T> lastDelivered();

    /** Revision of the last delivery, or -1 if nothing was delivered yet. */
    long lastDeliveredRevision();

    /**
     * Urgent lane (contracts/api-v1 §1, the {@code flushSync} analogue):
     * deliver the latest slice synchronously, coalescing with any scheduled
     * flush. Legal <b>only</b> on the owner entity thread (checked via the
     * subscription's {@link TickScheduler}); throws otherwise. Delivery
     * subscriptions only.
     */
    void flushNow();

    boolean isClosed();

    @Override
    void close();
}

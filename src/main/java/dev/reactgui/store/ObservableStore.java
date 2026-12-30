package dev.reactgui.store;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Observable store over an immutable snapshot {@code S} (contracts/api-v1 §1).
 * One store per aggregate family (PlayerStore keyed by UUID, QueueStore,
 * BoardStore &hellip;); granularity bounds the invalidation blast radius.
 *
 * <p>Semantics (normative):
 * <ul>
 *   <li>{@link #snapshot()} is referentially stable between commits;
 *       {@link #revision()} starts at 0 and increments by exactly 1 per
 *       commit, monotonically.</li>
 *   <li>{@link #publish} applies the operator to the current snapshot. If it
 *       returns the identical reference, the publish is a no-op bailout (no
 *       commit, no revision bump, no notification). Publish <b>only after</b>
 *       the underlying transaction commits; a rolled-back transaction must
 *       never publish (fail-closed).</li>
 *   <li>{@link #batch} stages several publishes into ONE commit (revision +1);
 *       if the runnable throws, staged changes roll back and nothing is
 *       committed. Intended for the single-writer worker thread; the whole
 *       batch body runs under the store lock.</li>
 *   <li>Batching: burst coalescing — N commits between flushes cause at most
 *       one delivery per subscription, O(1) memory (dirty flag + latest
 *       snapshot pointer). Level-triggered equality gate at flush: a slice
 *       that returns to its delivered value (A&rarr;B&rarr;A) delivers zero
 *       times; edge-triggered invalidation is forbidden (ADR A16).</li>
 *   <li>Ordering: subscribers observe increasing revisions, may skip
 *       intermediates, never out-of-order, never torn (all slices derive
 *       from one captured snapshot).</li>
 *   <li>Threading: {@code publish}/{@code batch} are thread-safe and may run
 *       on the async single-writer worker. Their only off-thread GUI effects
 *       are the reference swap, selector evaluation at publish-marking, dirty
 *       flags, and scheduler calls (contracts/api-v1 §8). Patch consumers run
 *       only on the subscription's owner thread.</li>
 * </ul>
 */
public interface ObservableStore<S> {

    /** Delivery lane options. {@code minIntervalMillis} throttles the deferred/ephemeral lane (0 = normal next-tick lane). */
    record DeliveryOptions(long minIntervalMillis) {
        public static final DeliveryOptions NONE = new DeliveryOptions(0L);

        public DeliveryOptions {
            if (minIntervalMillis < 0) throw new IllegalArgumentException("minIntervalMillis < 0");
        }
    }

    S snapshot();

    long revision();

    void publish(UnaryOperator<S> next);

    /** Several publishes as one commit; rolls back (no commit) if {@code writes} throws. */
    void batch(Runnable writes);

    /**
     * Publish-after-commit (contracts/api-v1 §1, fail-closed): runs the
     * transactional work first and publishes <em>only</em> if it completes.
     * If {@code tx} throws, nothing is published — no commit, no revision
     * bump, no invalidation — so a rolled-back transaction can never render.
     */
    default void publishAfterCommit(Runnable tx, UnaryOperator<S> next) {
        Objects.requireNonNull(tx, "tx");
        Objects.requireNonNull(next, "next");
        tx.run();
        publish(next);
    }

    /** Marking subscription: {@code onDirty} (no payload) fires at publish-marking when the slice changes, and once at subscribe. */
    <T> Subscription<S, T> subscribe(Selector<S, T> selector, Equality<? super T> equality, Runnable onDirty);

    default <T> Subscription<S, T> subscribe(Selector<S, T> selector, Runnable onDirty) {
        return subscribe(selector, Equality.valueEquality(), onDirty);
    }

    /** Delivery subscription on the normal next-tick lane. First flush is scheduled at subscribe time. */
    <T> Subscription<S, T> subscribe(Selector<S, T> selector, Equality<? super T> equality,
                                     TickScheduler scheduler, Consumer<? super T> onPatch);

    default <T> Subscription<S, T> subscribe(Selector<S, T> selector, TickScheduler scheduler,
                                             Consumer<? super T> onPatch) {
        return subscribe(selector, Equality.valueEquality(), scheduler, onPatch);
    }

    /** Delivery subscription with explicit lane options (e.g. throttled ephemeral slices &ge;200 ms, latest-wins). */
    <T> Subscription<S, T> subscribe(Selector<S, T> selector, Equality<? super T> equality,
                                     TickScheduler scheduler, DeliveryOptions options,
                                     Consumer<? super T> onPatch);

    default <T> Subscription<S, T> subscribe(Selector<S, T> selector, TickScheduler scheduler,
                                             DeliveryOptions options, Consumer<? super T> onPatch) {
        return subscribe(selector, Equality.valueEquality(), scheduler, options, onPatch);
    }
}

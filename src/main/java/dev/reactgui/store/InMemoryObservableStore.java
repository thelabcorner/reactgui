package dev.reactgui.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Thread-safe in-memory {@link ObservableStore}. See the interface for the
 * normative semantics. Implementation notes:
 * <ul>
 *   <li>Snapshot and revision live in one atomically-swapped state record, so
 *       a (snapshot, revision) pair is never torn.</li>
 *   <li>Commits (publish swap + selector marking) run under one lock; dirty
 *       callbacks and scheduler calls fire after the lock is released, so a
 *       listener may safely publish reentrantly.</li>
 *   <li>Delivery flushes clear the scheduled flag <em>before</em> evaluating,
 *       then re-check after the patch runs — a commit racing the patch either
 *       is captured by the in-flight flush's snapshot or schedules exactly one
 *       more flush (no lost wakeup, no same-tick loop).</li>
 * </ul>
 */
public final class InMemoryObservableStore<S> implements ObservableStore<S> {

    private record State<S>(S snapshot, long revision) { }

    private final AtomicReference<State<S>> state;
    private final Object commitLock = new Object();
    private final Set<Sub<?>> subscriptions = ConcurrentHashMap.newKeySet();

    // Batch staging; guarded by commitLock. batchDepth > 0 => publishes stage instead of committing.
    private int batchDepth;
    private S staged;
    private boolean stagedChanged;

    public InMemoryObservableStore(S initialSnapshot) {
        Objects.requireNonNull(initialSnapshot, "initialSnapshot");
        this.state = new AtomicReference<>(new State<>(initialSnapshot, 0L));
    }

    public static <S> InMemoryObservableStore<S> create(S initialSnapshot) {
        return new InMemoryObservableStore<>(initialSnapshot);
    }

    @Override
    public S snapshot() {
        return state.get().snapshot();
    }

    @Override
    public long revision() {
        return state.get().revision();
    }

    @Override
    public void publish(UnaryOperator<S> next) {
        Objects.requireNonNull(next, "next");
        List<Sub<?>> marked;
        synchronized (commitLock) {
            if (batchDepth > 0) {
                S applied = Objects.requireNonNull(next.apply(staged), "publish operator returned null");
                if (applied != staged) stagedChanged = true;
                staged = applied;
                return;
            }
            S current = state.get().snapshot();
            S applied = Objects.requireNonNull(next.apply(current), "publish operator returned null");
            if (applied == current) return; // bailout: identical reference, no commit
            marked = commitLocked(applied);
        }
        fireMarked(marked);
    }

    @Override
    public void batch(Runnable writes) {
        Objects.requireNonNull(writes, "writes");
        List<Sub<?>> marked = List.of();
        synchronized (commitLock) {
            if (batchDepth == 0) {
                staged = state.get().snapshot();
                stagedChanged = false;
            }
            S stagedBeforeLevel = staged;
            boolean changedBeforeLevel = stagedChanged;
            batchDepth++;
            try {
                writes.run();
            } catch (RuntimeException | Error e) {
                staged = stagedBeforeLevel; // roll back this level's staged publishes
                stagedChanged = changedBeforeLevel;
                batchDepth--;
                if (batchDepth == 0) staged = null;
                throw e;
            }
            batchDepth--;
            if (batchDepth == 0) {
                boolean changed = stagedChanged;
                S result = staged;
                staged = null;
                stagedChanged = false;
                if (changed && result != state.get().snapshot()) {
                    marked = commitLocked(result);
                }
            }
        }
        fireMarked(marked);
    }

    /** Lock held: swap state (revision +1) and mark subscriptions whose slice changed. */
    private List<Sub<?>> commitLocked(S next) {
        State<S> prev = state.get();
        state.set(new State<>(next, prev.revision() + 1));
        List<Sub<?>> marked = new ArrayList<>();
        for (Sub<?> sub : subscriptions) {
            if (sub.markIfChanged(next)) marked.add(sub);
        }
        return marked;
    }

    private void fireMarked(List<Sub<?>> marked) {
        for (Sub<?> sub : marked) sub.onMarked();
    }

    @Override
    public <T> Subscription<S, T> subscribe(Selector<S, T> selector, Equality<? super T> equality, Runnable onDirty) {
        Objects.requireNonNull(selector, "selector");
        Objects.requireNonNull(equality, "equality");
        Objects.requireNonNull(onDirty, "onDirty");
        Sub<T> sub = new Sub<>(selector, equality, null, null, DeliveryOptions.NONE, onDirty);
        synchronized (commitLock) {
            sub.lastEvaluated = selector.select(state.get().snapshot());
            subscriptions.add(sub);
        }
        // Initial dirty signal so a late subscriber renders at its next flush.
        if (!sub.isClosed()) onDirty.run();
        return sub;
    }

    @Override
    public <T> Subscription<S, T> subscribe(Selector<S, T> selector, Equality<? super T> equality,
                                            TickScheduler scheduler, Consumer<? super T> onPatch) {
        return subscribe(selector, equality, scheduler, DeliveryOptions.NONE, onPatch);
    }

    @Override
    public <T> Subscription<S, T> subscribe(Selector<S, T> selector, Equality<? super T> equality,
                                            TickScheduler scheduler, DeliveryOptions options,
                                            Consumer<? super T> onPatch) {
        Objects.requireNonNull(selector, "selector");
        Objects.requireNonNull(equality, "equality");
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(options, "options");
        Objects.requireNonNull(onPatch, "onPatch");
        Sub<T> sub = new Sub<>(selector, equality, scheduler, onPatch, options, null);
        synchronized (commitLock) {
            sub.lastEvaluated = selector.select(state.get().snapshot());
            subscriptions.add(sub);
        }
        // Late subscriber: schedule the first flush now so the current slice
        // is delivered on the next tick without waiting for a publish (AC2).
        sub.requestFlush();
        return sub;
    }

    private void unregister(Sub<?> sub) {
        subscriptions.remove(sub);
    }

    // ------------------------------------------------------------------ subscription

    private final class Sub<T> implements Subscription<S, T> {
        private final Selector<S, T> selector;
        @SuppressWarnings("unchecked")
        private final Equality<T> equality; // wildcard capture erased; callers pass Equality<? super T>
        private final TickScheduler scheduler; // null => marking-only
        private final Consumer<? super T> onPatch; // null => marking-only
        private final DeliveryOptions options;
        private final Runnable onDirty; // null => delivery

        private final AtomicBoolean closed = new AtomicBoolean();
        private final AtomicBoolean scheduled = new AtomicBoolean();
        private volatile TickScheduler.Handle pendingHandle;

        // Marking comparison base; written under store commitLock, read at flush via lastDelivered instead.
        private volatile T lastEvaluated;

        // Delivery bookkeeping; written on the owner thread at flush, read anywhere.
        private volatile T lastDelivered;
        private volatile boolean hasDelivered;
        private volatile long lastDeliveredRevision = -1L;
        private volatile long lastDeliveryMillis = -1L;
        private volatile RuntimeException lastFailure;

        Sub(Selector<S, T> selector, Equality<? super T> equality,
            TickScheduler scheduler, Consumer<? super T> onPatch, DeliveryOptions options, Runnable onDirty) {
            this.selector = selector;
            @SuppressWarnings("unchecked")
            Equality<T> eq = (Equality<T>) equality;
            this.equality = eq;
            this.scheduler = scheduler;
            this.onPatch = onPatch;
            this.options = options;
            this.onDirty = onDirty;
        }

        /** Lock held by store: returns true (and advances lastEvaluated) iff the slice changed. */
        boolean markIfChanged(S newSnapshot) {
            if (closed.get()) return false;
            T slice = selector.select(newSnapshot);
            if (equality.equal(slice, lastEvaluated)) return false;
            lastEvaluated = slice;
            return true;
        }

        void onMarked() {
            if (closed.get()) return;
            if (onDirty != null) {
                onDirty.run();
            } else {
                requestFlush();
            }
        }

        private void requestFlush() {
            if (closed.get() || scheduler == null) return;
            if (!scheduled.compareAndSet(false, true)) return; // already coalesced into pending flush
            pendingHandle = scheduler.schedule(this::flushTask, this::onRetired);
        }

        private void requestDelayedFlush(long delayMillis) {
            if (closed.get() || scheduler == null) return;
            if (!scheduled.compareAndSet(false, true)) return;
            pendingHandle = scheduler.scheduleDelayed(this::flushTask, this::onRetired, delayMillis);
        }

        private void flushTask() {
            scheduled.set(false);
            pendingHandle = null;
            if (closed.get()) return;
            doFlush(false);
        }

        private void doFlush(boolean urgent) {
            if (closed.get() || onPatch == null) return;
            long minInterval = options.minIntervalMillis();
            if (!urgent && minInterval > 0 && hasDelivered) {
                long remaining = minInterval - (scheduler.nowMillis() - lastDeliveryMillis);
                if (remaining > 0) { // throttled lane: latest-wins later, nothing dropped
                    scheduled.set(false);
                    requestDelayedFlush(remaining);
                    return;
                }
            }
            State<S> captured = state.get(); // single capture: tear-free slice + revision
            T slice = selector.select(captured.snapshot());
            if (hasDelivered && equality.equal(slice, lastDelivered)) return; // level gate (A->B->A = zero)
            // Record delivery BEFORE the patch so a publish racing the patch
            // is detected by the post-patch recheck below / a queued flush.
            lastDelivered = slice;
            hasDelivered = true;
            lastDeliveredRevision = captured.revision();
            lastDeliveryMillis = scheduler.nowMillis();
            try {
                onPatch.accept(slice);
            } catch (RuntimeException e) {
                lastFailure = e; // scheduled flag already cleared: never wedged
                throw e;
            }
            if (closed.get()) return;
            // A commit may have raced the patch: deliver the newer slice on a later tick.
            T now = selector.select(state.get().snapshot());
            if (!equality.equal(now, lastDelivered)) requestFlush();
        }

        private void onRetired() {
            close(); // owner gone: unsubscribe; sessions dispose path is idempotent with this
        }

        @Override
        public T select(S snapshot) {
            Objects.requireNonNull(snapshot, "snapshot");
            return selector.select(snapshot);
        }

        @Override
        public T latest() {
            return selector.select(state.get().snapshot());
        }

        @Override
        public Optional<T> lastDelivered() {
            return hasDelivered ? Optional.ofNullable(lastDelivered) : Optional.empty();
        }

        @Override
        public long lastDeliveredRevision() {
            return lastDeliveredRevision;
        }

        @Override
        public void flushNow() {
            if (onPatch == null) throw new IllegalStateException("marking-only subscription has no flush lane");
            if (closed.get()) return;
            if (!scheduler.isOwnerThread()) {
                throw new IllegalStateException(
                        "flushNow is only legal on the owner entity thread; schedule a normal flush instead");
            }
            TickScheduler.Handle pending = pendingHandle;
            scheduled.set(false);
            pendingHandle = null;
            if (pending != null) pending.cancel(); // coalesce with the scheduled flush
            doFlush(true); // urgent lane bypasses the throttle window
        }

        @Override
        public boolean isClosed() {
            return closed.get();
        }

        @Override
        public void close() {
            if (!closed.compareAndSet(false, true)) return;
            TickScheduler.Handle pending = pendingHandle;
            pendingHandle = null;
            scheduled.set(false);
            if (pending != null) pending.cancel();
            unregister(this);
        }

        /** Diagnostics for tests / sessions fail-close logging. */
        RuntimeException lastFailure() {
            return lastFailure;
        }
    }
}

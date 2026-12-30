package dev.reactgui.sync.binding;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Core topology engine (contracts/api-v1 §3 T1/T2/T3/T5, §1 batching, §8 threading).
 *
 * <p>Semantics baked in here, shared by every topology subclass:
 * <ul>
 *   <li><b>Event-based invalidation, never polling.</b> A model commit only marks
 *       subscribed viewers dirty ({@link #onCommit}); rendering happens solely in
 *       {@link #flush()} (the tick-batch, scheduled on viewer entity threads by
 *       the sessions lane). No timers, no reopen-per-tick.</li>
 *   <li><b>Burst coalescing.</b> N commits between flushes ⇒ at most one apply per
 *       viewer, at the latest revision ({@code O(1)} memory per viewer: dirty flag
 *       + last-applied revision).</li>
 *   <li><b>Derived membership.</b> {@link #syncMembership()} re-derives the live
 *       viewer set from {@link ViewerSource} on every flush: newcomers are late
 *       joiners (initial full render at the current revision — snapshot, never a
 *       replayed backlog), departed viewers are dropped. No parallel registry.</li>
 *   <li><b>Per-viewer failure isolation.</b> A throwing deriver/sink for one viewer
 *       retains that viewer's dirty flag for retry and is counted/reported; other
 *       viewers in the same flush are unaffected (ADR A17: closing the failed
 *       session is the sessions lane's call, surfaced via {@link FlushReport} /
 *       {@link #lastFailure(UUID)}).</li>
 *       <li><b>Resync-on-gap (T5).</b> With {@code gapWindow > 0}, a viewer whose
 *       applied revision lags the captured revision by more than the window is
 *       counted as resynced when that full-snapshot apply succeeds (skipped or
 *       failed applies never count — a retry counts once, on its success; the
 *       count makes the gap observable/testable).</li>
 * </ul>
 *
 * <p>Threading: {@code onCommit} may run on any thread and only mutates
 * concurrent collections. {@link #flush()} must run on the viewers' entity
 * thread in production (Paper: main thread). {@link #join}/{@link #leave} are
 * normally driven by {@link #syncMembership()} derivation; explicit calls are
 * for fixed-membership topologies (T1) and tests.
 */
public class ProjectionBinding<S, D> implements AutoCloseable {

    /** Derives one viewer's projection; empty = viewer not interested in this snapshot (T5). */
    @FunctionalInterface
    public interface Deriver<S, D> {
        Optional<D> derive(UUID viewer, S snapshot);
    }

    /** Outcome of one tick-batch flush. */
    public record FlushReport(int applied, int skippedNotInterested, int failed, int resyncs, long revision) {}

    private record SubState(long lastAppliedRev, boolean pendingInitial) {}

    protected final ModelSource<S> source;
    private final Deriver<S, D> deriver;
    private final ProjectionSink<D> sink;
    private final ViewerSource viewers;
    private final String topic;
    private final long gapWindow;

    private final Map<UUID, SubState> subs = new ConcurrentHashMap<>();
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> resyncCounts = new ConcurrentHashMap<>();
    private final Map<UUID, RuntimeException> failures = new ConcurrentHashMap<>();
    private final AutoCloseable subscription;
    private volatile long latestRevSeen;
    private volatile boolean closed;

    protected ProjectionBinding(ModelSource<S> source, Deriver<S, D> deriver, ProjectionSink<D> sink,
                                ViewerSource viewers, String topic, long gapWindow) {
        this.source = java.util.Objects.requireNonNull(source, "source");
        this.deriver = java.util.Objects.requireNonNull(deriver, "deriver");
        this.sink = java.util.Objects.requireNonNull(sink, "sink");
        this.viewers = java.util.Objects.requireNonNull(viewers, "viewers");
        this.topic = java.util.Objects.requireNonNull(topic, "topic");
        this.gapWindow = gapWindow;
        this.latestRevSeen = source.revision();
        this.subscription = source.subscribe(this::onCommit);
    }

    /** Hook for fixed-membership topologies (T1) to reject non-owner joins. */
    protected void validateJoin(UUID viewer) {
    }

    /** Any-thread commit marker: dirty flags only, never renders. */
    private void onCommit(long revision) {
        if (closed) {
            return;
        }
        latestRevSeen = revision;
        dirty.addAll(subs.keySet());
    }

    /** Subscribes a viewer; its first flush renders the full current snapshot (late-joiner rule). */
    public void join(UUID viewer) {
        validateJoin(viewer);
        subs.putIfAbsent(viewer, new SubState(-1, true));
        dirty.add(viewer);
    }

    /** Drops a viewer immediately (quit/close): no further applies, state purged. */
    public void leave(UUID viewer) {
        subs.remove(viewer);
        dirty.remove(viewer);
        resyncCounts.remove(viewer);
        failures.remove(viewer);
    }

    /**
     * Re-derives membership from the {@link ViewerSource}: joins late viewers,
     * drops departed ones. Returns how many viewers joined.
     */
    public int syncMembership() {
        Set<UUID> live = viewers.liveViewers(topic);
        int joined = 0;
        for (UUID v : live) {
            if (!subs.containsKey(v)) {
                join(v);
                joined++;
            }
        }
        for (UUID v : new ArrayList<>(subs.keySet())) {
            if (!live.contains(v)) {
                leave(v);
            }
        }
        return joined;
    }

    public boolean isSubscribed(UUID viewer) {
        return subs.containsKey(viewer);
    }

    public int subscriberCount() {
        return subs.size();
    }

    /** Last revision successfully applied (or interest-skipped) for a viewer; -1 if none/unknown. */
    public long appliedRevision(UUID viewer) {
        SubState s = subs.get(viewer);
        return s == null ? -1 : s.lastAppliedRev();
    }

    public long resyncCount(UUID viewer) {
        return resyncCounts.getOrDefault(viewer, 0L);
    }

    /** Most recent deriver/sink failure for a viewer, cleared on next success. */
    public Optional<RuntimeException> lastFailure(UUID viewer) {
        return Optional.ofNullable(failures.get(viewer));
    }

    /** Tears down the model subscription. Idempotent. */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            subscription.close();
        } catch (Exception ignored) {
            // unsubscribe failure during teardown must not mask shutdown
        }
        subs.clear();
        dirty.clear();
    }

    /**
     * One tick-batch: syncs membership, captures ONE tear-free (snapshot, revision)
     * pair, then applies its derivation to every dirty viewer exactly once.
     * Commits racing the flush re-dirty their viewers for the next batch.
     */
    public FlushReport flush() {
        syncMembership();
        long rev = source.revision();
        if (dirty.isEmpty()) {
            return new FlushReport(0, 0, 0, 0, rev);
        }
        S snapshot = source.snapshot();
        // Pair capture: retry briefly if a publish tears snapshot/revision.
        for (int attempt = 0; attempt < 4; attempt++) {
            long r1 = source.revision();
            snapshot = source.snapshot();
            rev = source.revision();
            if (r1 == rev) {
                break;
            }
        }
        int applied = 0;
        int skipped = 0;
        int failed = 0;
        int resyncs = 0;
        for (UUID viewer : new ArrayList<>(dirty)) {
            SubState st = subs.get(viewer);
            if (st == null) {
                dirty.remove(viewer);
                continue;
            }
            dirty.remove(viewer);
            boolean resyncGap = gapWindow > 0 && !st.pendingInitial() && st.lastAppliedRev() >= 0
                    && rev - st.lastAppliedRev() > gapWindow;
            try {
                Optional<D> projection = deriver.derive(viewer, snapshot);
                if (projection.isEmpty()) {
                    skipped++;
                    subs.put(viewer, new SubState(rev, false));
                    failures.remove(viewer);
                    continue;
                }
                sink.apply(viewer, projection.get(), rev);
                applied++;
                if (resyncGap) {
                    // Counted only on the apply path: skipped viewers render nothing,
                    // and a failed apply retries next batch without double-counting.
                    resyncCounts.merge(viewer, 1L, Long::sum);
                    resyncs++;
                }
                subs.put(viewer, new SubState(rev, false));
                failures.remove(viewer);
            } catch (RuntimeException e) {
                failed++;
                failures.put(viewer, e);
                dirty.add(viewer); // retry next batch; other viewers unaffected
            }
            // A commit raced us after capture: stay dirty for the next batch.
            if (latestRevSeen > rev) {
                dirty.add(viewer);
            }
        }
        return new FlushReport(applied, skipped, failed, resyncs, rev);
    }
}

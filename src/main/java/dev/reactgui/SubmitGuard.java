package dev.reactgui;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Once-per-(viewer,key) execution guard behind {@link ClickCtx#submit}
 * (incident I1, ADR-0002 M7 retained-key TTL — ratified parameters in
 * shared {@code impl/m7-ttl-proposal}).
 *
 * <p>Semantics:
 * <ul>
 *   <li>While an execution is in flight, duplicate submits of the same
 *       (viewer,key) are absorbed (return {@code false}).</li>
 *   <li>When execution finishes — success <em>or</em> throw — the key is
 *       <b>retained</b> for {@link #COMPLETED_TTL} (5 min, absolute from
 *       completion; replays do not extend it). A retry inside the TTL
 *       <b>replays</b>: it does not re-execute and returns {@code false}
 *       (the boolean API cannot distinguish replay from in-flight absorb;
 *       receipt refresh is the handler's job from aggregate state).
 *       This is the Stripe-style safety the finally-release semantics lacked:
 *       a post-charge throw no longer invites a duplicate charge on retry.
 *       The key is never wedged — in-flight state always clears.</li>
 *   <li>After TTL expiry or cap eviction the key may execute again
 *       (documented residual: replay safety ends at TTL; persisted
 *       aggregates remain the authority for money, never this in-memory guard).
 *       Post-TTL re-executions are observable via
 *       {@link #expiredReexecutionCount()}.</li>
 *   <li>Retention is viewer-scoped and survives quit/relog within TTL by
 *       design (actor-keyed, eviction only by TTL/cap — never by session
 *       dispose; contrast burst/cooldown UX state, which does evict on quit).</li>
 * </ul>
 *
 * <p>Bounded: at most {@link #MAX_COMPLETED} retained keys (access-order LRU
 * eldest eviction) with lazy expiry purge on access — no background thread.
 * The clock is injectable and must be monotonic (default: {@code nanoTime}-derived
 * millis); wall-clock jumps must not resurrect or prematurely expire keys.
 * Cooldowns are UX; this guard is the security mechanism.
 */
public final class SubmitGuard {

    /** Absolute retention window for completed (viewer,key) submissions. */
    public static final Duration COMPLETED_TTL = Duration.ofMinutes(5);

    /** Maximum retained completed keys (global across viewers); eldest evicted (LRU by access). */
    public static final int MAX_COMPLETED = 4096;

    /** Scope for the deprecated unscoped legacy API. */
    private static final UUID LEGACY_VIEWER = new UUID(0L, 0L);

    private record ScopeKey(UUID viewer, String key) {}

    private final LongSupplier clockMillis;
    private final AtomicLong expiredReexecutions = new AtomicLong();
    private final Set<ScopeKey> inFlight = ConcurrentHashMap.newKeySet();
    private final Map<ScopeKey, Long> completed = new LinkedHashMap<>(128, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<ScopeKey, Long> eldest) {
            return size() > MAX_COMPLETED;
        }
    };

    public SubmitGuard() {
        this(() -> System.nanoTime() / 1_000_000L);
    }

    /** @param clockMillis monotonic millisecond clock (tests inject a fake) */
    public SubmitGuard(LongSupplier clockMillis) {
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
    }

    /**
     * Executes {@code action} iff (viewer,key) is neither in flight nor retained
     * as completed within TTL.
     *
     * @return {@code true} if the action executed (a throw propagates after the
     *         key is retained — retry within TTL replays instead of re-executing);
     *         {@code false} if absorbed as in-flight duplicate or TTL replay
     */
    public boolean trySubmit(UUID viewer, String idempotencyKey, Runnable action) {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(action, "action");
        ScopeKey scoped = new ScopeKey(viewer, idempotencyKey);
        long now = clockMillis.getAsLong();
        synchronized (completed) {
            // Check this key BEFORE head purge: purge would remove the expired
            // entry first and mask the observable post-TTL re-execution.
            Long doneAt = completed.get(scoped); // access-order touch only; timestamp unchanged (absolute TTL)
            if (doneAt != null) {
                if (now - doneAt < COMPLETED_TTL.toMillis()) {
                    return false; // replay within TTL: never re-execute
                }
                completed.remove(scoped); // expired: fall through to re-execution
                expiredReexecutions.incrementAndGet(); // observable post-TTL re-execution (M7)
            }
            purgeExpiredLocked(now);
        }
        if (!inFlight.add(scoped)) {
            return false; // in-flight duplicate absorbed
        }
        try {
            action.run();
            return true;
        } finally {
            inFlight.remove(scoped); // never wedged, even on throw
            synchronized (completed) {
                completed.put(scoped, clockMillis.getAsLong());
            }
        }
    }

    /**
     * Legacy unscoped submit (sentinel viewer scope). Prefer
     * {@link #trySubmit(UUID, String, Runnable)} so retention is explicitly
     * viewer-scoped; prefixed string keys (events listener) remain isolated
     * under the sentinel.
     *
     * @deprecated use the viewer-scoped overload
     */
    @Deprecated
    public boolean trySubmit(String idempotencyKey, Runnable action) {
        return trySubmit(LEGACY_VIEWER, idempotencyKey, action);
    }

    public boolean isInFlight(UUID viewer, String idempotencyKey) {
        return inFlight.contains(new ScopeKey(viewer, idempotencyKey));
    }

    /** @deprecated legacy unscoped probe; use {@link #isInFlight(UUID, String)} */
    @Deprecated
    public boolean isInFlight(String idempotencyKey) {
        return isInFlight(LEGACY_VIEWER, idempotencyKey);
    }

    /** @return true if (viewer,key) is retained as completed and unexpired (observable replay state) */
    public boolean isCompleted(UUID viewer, String idempotencyKey) {
        long now = clockMillis.getAsLong();
        synchronized (completed) {
            purgeExpiredLocked(now);
            Long doneAt = completed.get(new ScopeKey(viewer, idempotencyKey));
            return doneAt != null && now - doneAt < COMPLETED_TTL.toMillis();
        }
    }

    /** Submissions that re-executed because their retained entry had expired (age >= TTL). */
    public long expiredReexecutionCount() {
        return expiredReexecutions.get();
    }

    public int inFlightCount() {
        return inFlight.size();
    }

    /** Retained unexpired completed keys (purges expired first). */
    public int completedCount() {
        long now = clockMillis.getAsLong();
        synchronized (completed) {
            purgeExpiredLocked(now);
            return completed.size();
        }
    }

    /** Head purge: timestamps are insertion-ordered, so expired entries cluster at the eldest end. */
    private void purgeExpiredLocked(long now) {
        long ttl = COMPLETED_TTL.toMillis();
        Iterator<Map.Entry<ScopeKey, Long>> it = completed.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<ScopeKey, Long> eldest = it.next();
            if (now - eldest.getValue() >= ttl) {
                it.remove();
            } else {
                break;
            }
        }
    }
}

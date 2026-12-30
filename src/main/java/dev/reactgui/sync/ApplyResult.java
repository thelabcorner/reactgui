package dev.reactgui.sync;

import java.util.Optional;

/**
 * Outcome of applying one intent at a serialization point (contracts/api-v1 §3 T4;
 * research/sync §3 C1/C5). Canonical intent-result type for the sync lane;
 * {@code SyncRoom} commits and the events lane's intent handlers both speak it.
 *
 * <p>Separation of concerns: events-lane {@code ClickCtx.submit(key, task)} is the
 * boolean once-per-key click guard (UX/admission). {@code ApplyResult} is the
 * MODEL's verdict on an intent (which may be submitted inside that guard):
 * handlers map {@code rejected} to {@code ctx.deny(detail)} and {@code applied}
 * to a refresh. Idempotent retries replay the stored outcome
 * ({@link Applied#replayed()}), including rejections.
 *
 * @param <V> cell value type of the room that produced the result (phantom here)
 */
public sealed interface ApplyResult<V> permits ApplyResult.Applied, ApplyResult.Rejected {

    /** Enumerated rejection reasons (§3 C5). Applied intents never carry one. */
    enum Reason { STALE_REV, CELL_BUSY, PHASE_CLOSED, FORBIDDEN, INVARIANT, RATE_LIMITED, ROOM_CLOSED }

    /** Accepted intent. {@code seq=-1} marks an ephemeral presence update (no log/rev bump). */
    record Applied<V>(long seq, String cellId, long cellRev, boolean replayed, boolean ephemeral)
            implements ApplyResult<V> {
        /** Same outcome flagged as an idempotent replay (no re-application happened). */
        public Applied<V> asReplay() {
            return new Applied<>(seq, cellId, cellRev, true, ephemeral);
        }
    }

    /** Refused intent; model state untouched. {@code detail} is for logs/deny messages. */
    record Rejected<V>(Reason reason, String detail) implements ApplyResult<V> {
    }

    default boolean accepted() {
        return this instanceof Applied<?>;
    }

    default Optional<Reason> rejectionReason() {
        return this instanceof Rejected<?> rejected ? Optional.of(rejected.reason()) : Optional.empty();
    }
}

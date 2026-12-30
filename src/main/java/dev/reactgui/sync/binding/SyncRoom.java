package dev.reactgui.sync.binding;

import dev.reactgui.sync.ApplyResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * T4 — M:N synchronized interactive room (contracts/api-v1 §3; research/sync §3 C1–C12).
 *
 * <p>Server-authoritative semantics: viewers never mutate state directly. A click
 * becomes an {@link Intent}; intents pass through this single serialization point
 * ({@code synchronized} submit = the room's total order, commit order = arrival
 * order, no client clock, no silent last-writer-wins). Validation happens at
 * APPLY time against current state, role, phase and the cell's declared policy.
 * Outcomes are the shared {@link ApplyResult} type ({@code dev.reactgui.sync}).
 *
 * <p>Cell policies: {@code OCC} (compare-and-set on cell revision),
 * {@code EXCLUSIVE_LEASE} (first committer holds the cell until TTL/leave/CLEAR),
 * {@code COMMUTATIVE_APPEND} (grow-only; both concurrent appends apply in arrival
 * order), {@code EPHEMERAL_PRESENCE} (viewing-cell presence only — excluded from
 * the commit log and revision).
 *
 * <p>Idempotency: {@code (actor, idempotencyKey)} outcomes are recorded; a retry
 * replays the original outcome (including appends — never double-applied).
 * Retained outcomes carry an absolute 30-minute TTL from store time (replay does
 * not extend it) and a 4096-entry access-order LRU cap per room (M7); expiry is
 * purged lazily on submit/undo access paths. Outcomes survive {@link #leave} and
 * session dispose within TTL (actor-keyed, not session-keyed). The injected
 * {@code clockMillis} must be monotonic — wall-clock jumps must not expire early
 * or resurrect (a backwards step yields negative age, which never expires).
 * Rejections are enumerated ({@link ApplyResult.Reason}) and never mutate state.
 * Undo is a NEW compensating commit by a STAFF member (staff separation), never
 * a history rewrite. Presence roster is derived from the member registry.
 *
 * <p>Threading: all public methods are synchronized on the room instance — that
 * lock IS the serialization point. Callers on player entity threads submit
 * intents; this class touches no Bukkit state.
 */
public final class SyncRoom<V> {

    public enum Role { VIEWER, EDITOR, STAFF }

    public enum CellPolicy { EXCLUSIVE_LEASE, OCC, COMMUTATIVE_APPEND, EPHEMERAL_PRESENCE }

    public enum OpKind { SET, APPEND, CLEAR }

    /** A viewer's requested mutation. {@code expectedRev} gates OCC cells (-1 = unused elsewhere). */
    public record Intent<V>(String roomId, UUID actor, long actorSeq, String cellId,
                            OpKind op, V value, long expectedRev, String idempotencyKey) {
        public Intent {
            Objects.requireNonNull(roomId, "roomId");
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(cellId, "cellId");
            Objects.requireNonNull(op, "op");
            Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        }
    }

    /** Ephemeral, TTL-bound, never committed/persisted. */
    public record Presence(UUID actor, String viewingCellId, long expiresAtMillis) {
    }

    public record CellView<V>(CellPolicy policy, Optional<V> current, List<V> appended,
                              long cellRev, Optional<UUID> leaseOwner) {
    }

    /** Late-joiner snapshot: full current state at {@code revision}. */
    public record Snapshot<V>(String roomId, long revision, boolean phaseOpen, boolean closed,
                              Map<String, CellView<V>> cells) {
    }

    private record Lease(UUID owner, long expiresAtMillis) {
    }

    private record Commit<V>(long seq, String cellId, OpKind kind, Optional<V> prevCurrent,
                             V appendedValue, int appendIndex, Long compensatesSeq) {
    }

    private record OutcomeKey(UUID actor, String idempotencyKey) {
    }

    /** M7: retained-outcome lifetime from STORE time; replay never extends it. */
    static final long OUTCOME_TTL_MILLIS = 30L * 60L * 1000L;

    /** M7: retained outcomes per room; access-order LRU eldest eviction beyond this. */
    static final int MAX_OUTCOMES = 4096;

    /** An outcome plus its store timestamp (the TTL anchor — access touches never move it). */
    private record StoredOutcome<V>(ApplyResult<V> result, long storedAtMillis) {
    }

    private static final class Cell<V> {
        final CellPolicy policy;
        V current;
        boolean hasCurrent;
        final List<V> appended = new ArrayList<>();
        long cellRev;
        Lease lease;

        Cell(CellPolicy policy) {
            this.policy = policy;
        }
    }

    private final String roomId;
    private final LongSupplier clockMillis;
    private final long leaseTtlMillis;
    private final long presenceTtlMillis;

    private final Map<String, Cell<V>> cells = new LinkedHashMap<>();
    private final Map<UUID, Role> members = new LinkedHashMap<>();
    private final Map<UUID, Presence> presence = new LinkedHashMap<>();
    private final List<Commit<V>> log = new ArrayList<>();
    // Access-order LRU (touch affects eviction order only, never the TTL timestamp).
    private final Map<OutcomeKey, StoredOutcome<V>> outcomes = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<OutcomeKey, StoredOutcome<V>> eldest) {
            return size() > MAX_OUTCOMES;
        }
    };
    private long expiredOutcomeCount; // guarded by the room lock; cap evictions are not counted here
    private final Set<Long> undoneSeqs = new java.util.HashSet<>();

    private long lastSeq;
    private boolean phaseOpen = true;
    private boolean closed;

    public SyncRoom(String roomId, LongSupplier clockMillis, long leaseTtlMillis, long presenceTtlMillis) {
        this.roomId = Objects.requireNonNull(roomId, "roomId");
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
        if (leaseTtlMillis <= 0 || presenceTtlMillis <= 0) {
            throw new IllegalArgumentException("TTLs must be positive");
        }
        this.leaseTtlMillis = leaseTtlMillis;
        this.presenceTtlMillis = presenceTtlMillis;
    }

    /** Declares a cell once with its conflict policy (room-definition time). */
    public synchronized void declareCell(String cellId, CellPolicy policy) {
        Cell<V> existing = cells.get(cellId);
        if (existing != null) {
            if (existing.policy != policy) {
                throw new IllegalStateException("cell " + cellId + " already declared " + existing.policy);
            }
            return;
        }
        cells.put(cellId, new Cell<>(policy));
    }

    public synchronized void join(UUID actor, Role role) {
        members.put(Objects.requireNonNull(actor, "actor"), Objects.requireNonNull(role, "role"));
    }

    /** Removes membership + presence and releases every lease the actor holds. */
    public synchronized void leave(UUID actor) {
        members.remove(actor);
        presence.remove(actor);
        for (Cell<V> cell : cells.values()) {
            if (cell.lease != null && cell.lease.owner().equals(actor)) {
                cell.lease = null;
            }
        }
    }

    /** Roster derived from the member registry (never a parallel set). */
    public synchronized Set<UUID> roster() {
        return Set.copyOf(members.keySet());
    }

    public synchronized void setPhaseOpen(boolean open) {
        this.phaseOpen = open;
    }

    /** Terminal close: all further intents reject ROOM_CLOSED (idempotent replays still answered). */
    public synchronized void close() {
        this.closed = true;
    }

    public synchronized long revision() {
        return lastSeq;
    }

    public synchronized long cellRev(String cellId) {
        Cell<V> cell = cells.get(cellId);
        return cell == null ? -1 : cell.cellRev;
    }

    public synchronized Optional<UUID> leaseOwner(String cellId) {
        Cell<V> cell = cells.get(cellId);
        if (cell == null || cell.lease == null) {
            return Optional.empty();
        }
        if (cell.lease.expiresAtMillis() <= clockMillis.getAsLong()) {
            cell.lease = null;
            return Optional.empty();
        }
        return Optional.of(cell.lease.owner());
    }

    /** Full current state for a late joiner (snapshot@revision, no backlog). */
    public synchronized Snapshot<V> snapshot() {
        Map<String, CellView<V>> view = new LinkedHashMap<>();
        for (Map.Entry<String, Cell<V>> e : cells.entrySet()) {
            Cell<V> c = e.getValue();
            view.put(e.getKey(), new CellView<>(c.policy,
                    c.hasCurrent ? Optional.ofNullable(c.current) : Optional.empty(),
                    List.copyOf(c.appended), c.cellRev, leaseOwner(e.getKey())));
        }
        return new Snapshot<>(roomId, lastSeq, phaseOpen, closed, Map.copyOf(view));
    }

    /** Accepted commits in seq order (audit trail; rejections never appear). */
    public synchronized List<Long> committedSeqs() {
        return log.stream().map(Commit::seq).toList();
    }

    /** M7: outcomes discarded as expired (observable expiry; LRU cap evictions excluded). */
    public synchronized long expiredOutcomeCount() {
        return expiredOutcomeCount;
    }

    /** M7: currently retained outcomes. Expiry is lazy: stale entries drop on next submit/undo access. */
    public synchronized int retainedOutcomeCount() {
        return outcomes.size();
    }

    private boolean isOutcomeExpired(StoredOutcome<V> outcome, long now) {
        return now - outcome.storedAtMillis() >= OUTCOME_TTL_MILLIS; // negative age (clock stepped back) never expires
    }

    /** Lazy expiry purge on the submit/undo access paths (no background thread). Caller holds the room lock. */
    private void purgeExpiredOutcomes(long now) {
        var it = outcomes.entrySet().iterator();
        while (it.hasNext()) {
            if (isOutcomeExpired(it.next().getValue(), now)) {
                it.remove();
                expiredOutcomeCount++;
            }
        }
    }

    /** Live prior outcome for {@code key} after lazy purge, or null (absent/expired = re-execute allowed). */
    private ApplyResult<V> priorOutcome(OutcomeKey key, long now) {
        purgeExpiredOutcomes(now);
        StoredOutcome<V> stored = outcomes.get(key); // access touch: eviction order only, never the timestamp
        return stored == null ? null : stored.result();
    }

    /** Retain an outcome stamped at {@code now} (absolute TTL anchor). Caller holds the room lock. */
    private void storeOutcome(OutcomeKey key, ApplyResult<V> result, long now) {
        purgeExpiredOutcomes(now);
        outcomes.put(key, new StoredOutcome<>(result, now));
    }

    /**
     * The serialization point: validates and applies one intent, or rejects it
     * with an enumerated reason. Idempotent retries replay the stored outcome.
     */
    public synchronized ApplyResult<V> submit(Intent<V> intent) {
        Objects.requireNonNull(intent, "intent");
        OutcomeKey key = new OutcomeKey(intent.actor(), intent.idempotencyKey());
        long now = clockMillis.getAsLong();
        ApplyResult<V> prior = priorOutcome(key, now);
        if (prior instanceof ApplyResult.Applied<V> applied) {
            return applied.asReplay();
        }
        if (prior instanceof ApplyResult.Rejected<V> rejected) {
            return rejected;
        }
        ApplyResult<V> result = applyIntent(intent);
        storeOutcome(key, result, now);
        return result;
    }

    private ApplyResult<V> applyIntent(Intent<V> intent) {
        if (!roomId.equals(intent.roomId())) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.INVARIANT, "room mismatch: " + intent.roomId());
        }
        if (closed) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.ROOM_CLOSED, "room " + roomId + " closed");
        }
        Role role = members.get(intent.actor());
        if (role == null || role == Role.VIEWER) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.FORBIDDEN, "actor lacks editor role");
        }
        if (!phaseOpen) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.PHASE_CLOSED, "room phase is closed");
        }
        Cell<V> cell = cells.get(intent.cellId());
        if (cell == null) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.INVARIANT, "undeclared cell: " + intent.cellId());
        }
        long now = clockMillis.getAsLong();
        if (cell.lease != null && cell.lease.expiresAtMillis() <= now) {
            cell.lease = null;
        }
        return switch (cell.policy) {
            case EPHEMERAL_PRESENCE -> ephemeralIntent(intent, cell, now);
            case OCC -> occIntent(intent, cell);
            case EXCLUSIVE_LEASE -> leaseIntent(intent, cell, now);
            case COMMUTATIVE_APPEND -> appendIntent(intent, cell);
        };
    }

    private ApplyResult<V> ephemeralIntent(Intent<V> intent, Cell<V> cell, long now) {
        // Presence-only: no seq, no cellRev bump, no log entry.
        presence.put(intent.actor(), new Presence(intent.actor(), intent.cellId(), now + presenceTtlMillis));
        return new ApplyResult.Applied<>(-1, intent.cellId(), cell.cellRev, false, true);
    }

    private ApplyResult<V> occIntent(Intent<V> intent, Cell<V> cell) {
        if (intent.op() == OpKind.APPEND) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.INVARIANT, "APPEND requires COMMUTATIVE_APPEND cell");
        }
        if (intent.expectedRev() != cell.cellRev) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.STALE_REV,
                    "expectedRev " + intent.expectedRev() + " != cellRev " + cell.cellRev);
        }
        return commitSet(intent, cell);
    }

    private ApplyResult<V> leaseIntent(Intent<V> intent, Cell<V> cell, long now) {
        if (intent.op() == OpKind.APPEND) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.INVARIANT, "APPEND requires COMMUTATIVE_APPEND cell");
        }
        if (cell.lease != null && !cell.lease.owner().equals(intent.actor())) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.CELL_BUSY, "cell leased by " + cell.lease.owner());
        }
        ApplyResult<V> result = commitSet(intent, cell);
        if (result instanceof ApplyResult.Applied<?>) {
            cell.lease = intent.op() == OpKind.CLEAR
                    ? null
                    : new Lease(intent.actor(), now + leaseTtlMillis);
        }
        return result;
    }

    private ApplyResult<V> appendIntent(Intent<V> intent, Cell<V> cell) {
        if (intent.op() != OpKind.APPEND) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.INVARIANT, "only APPEND allowed on COMMUTATIVE_APPEND cell");
        }
        if (intent.value() == null) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.INVARIANT, "APPEND requires a value");
        }
        int index = cell.appended.size();
        cell.appended.add(intent.value());
        cell.cellRev++;
        long seq = ++lastSeq;
        log.add(new Commit<>(seq, intent.cellId(), OpKind.APPEND, Optional.empty(), intent.value(), index, null));
        return new ApplyResult.Applied<>(seq, intent.cellId(), cell.cellRev, false, false);
    }

    private ApplyResult<V> commitSet(Intent<V> intent, Cell<V> cell) {
        Optional<V> prev = cell.hasCurrent ? Optional.ofNullable(cell.current) : Optional.empty();
        if (intent.op() == OpKind.CLEAR) {
            cell.current = null;
            cell.hasCurrent = false;
        } else {
            cell.current = intent.value();
            cell.hasCurrent = true;
        }
        cell.cellRev++;
        long seq = ++lastSeq;
        log.add(new Commit<>(seq, intent.cellId(), intent.op(), prev, null, -1, null));
        return new ApplyResult.Applied<>(seq, intent.cellId(), cell.cellRev, false, false);
    }

    /**
     * Staff undo as a new compensating commit (never a rewrite). Restores the
     * pre-commit value for SET/CLEAR, removes the appended entry for APPEND.
     */
    public synchronized ApplyResult<V> undo(UUID staffActor, long targetSeq, String idempotencyKey) {
        OutcomeKey key = new OutcomeKey(staffActor, idempotencyKey);
        long now = clockMillis.getAsLong();
        ApplyResult<V> prior = priorOutcome(key, now);
        if (prior instanceof ApplyResult.Applied<V> applied) {
            return applied.asReplay();
        }
        if (prior instanceof ApplyResult.Rejected<V> rejected) {
            return rejected;
        }
        ApplyResult<V> result = applyUndo(staffActor, targetSeq);
        storeOutcome(key, result, now);
        return result;
    }

    private ApplyResult<V> applyUndo(UUID staffActor, long targetSeq) {
        if (closed) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.ROOM_CLOSED, "room " + roomId + " closed");
        }
        if (members.get(staffActor) != Role.STAFF) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.FORBIDDEN, "undo requires STAFF role");
        }
        Commit<V> target = null;
        for (Commit<V> c : log) {
            if (c.seq() == targetSeq) {
                target = c;
                break;
            }
        }
        if (target == null) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.INVARIANT, "unknown seq " + targetSeq);
        }
        if (!undoneSeqs.add(targetSeq)) {
            return new ApplyResult.Rejected<>(ApplyResult.Reason.INVARIANT, "seq " + targetSeq + " already undone");
        }
        Cell<V> cell = cells.get(target.cellId());
        OpKind inverseKind;
        if (target.kind() == OpKind.APPEND) {
            if (target.appendIndex() < 0 || target.appendIndex() >= cell.appended.size()) {
                return new ApplyResult.Rejected<>(ApplyResult.Reason.INVARIANT, "append entry already gone");
            }
            cell.appended.remove(target.appendIndex());
            inverseKind = OpKind.CLEAR;
        } else {
            cell.current = target.prevCurrent().orElse(null);
            cell.hasCurrent = target.prevCurrent().isPresent();
            inverseKind = OpKind.SET;
        }
        cell.cellRev++;
        long seq = ++lastSeq;
        log.add(new Commit<>(seq, target.cellId(), inverseKind, Optional.empty(), null, -1, targetSeq));
        return new ApplyResult.Applied<>(seq, target.cellId(), cell.cellRev, false, false);
    }

    /** Ephemeral presence update (any member incl. VIEWER). Returns false for non-members. */
    public synchronized boolean updatePresence(UUID actor, String viewingCellId) {
        if (!members.containsKey(actor)) {
            return false;
        }
        presence.put(actor, new Presence(actor, viewingCellId, clockMillis.getAsLong() + presenceTtlMillis));
        return true;
    }

    public synchronized Optional<Presence> presenceOf(UUID actor) {
        Presence p = presence.get(actor);
        if (p == null) {
            return Optional.empty();
        }
        if (p.expiresAtMillis() <= clockMillis.getAsLong()) {
            presence.remove(actor);
            return Optional.empty();
        }
        return Optional.of(p);
    }

    /** Unexpired presence entries, derived from member presence state. */
    public synchronized List<Presence> presenceRoster() {
        long now = clockMillis.getAsLong();
        presence.values().removeIf(p -> p.expiresAtMillis() <= now);
        return List.copyOf(presence.values());
    }

    public synchronized int prunePresence() {
        long now = clockMillis.getAsLong();
        int before = presence.size();
        presence.values().removeIf(p -> p.expiresAtMillis() <= now);
        return before - presence.size();
    }
}

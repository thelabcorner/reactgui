package dev.reactgui.sync.binding;

import dev.reactgui.sync.ApplyResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T4 SyncRoom pins (research/sync §3): server-authoritative ordering, OCC/lease/
 * append conflict rules, idempotent replay, roles, ephemeral presence, staff undo.
 */
class SyncRoomTest {

    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final UUID VERA = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    private static final UUID SAM = UUID.fromString("00000000-0000-0000-0000-000000000051");

    private AtomicLong now;
    private SyncRoom<String> room;

    @BeforeEach
    void setUp() {
        now = new AtomicLong(1_000);
        room = new SyncRoom<>("room-1", now::get, 10_000, 5_000);
        room.declareCell("title", SyncRoom.CellPolicy.OCC);
        room.declareCell("held", SyncRoom.CellPolicy.EXCLUSIVE_LEASE);
        room.declareCell("log", SyncRoom.CellPolicy.COMMUTATIVE_APPEND);
        room.declareCell("hover", SyncRoom.CellPolicy.EPHEMERAL_PRESENCE);
        room.join(ALICE, SyncRoom.Role.EDITOR);
        room.join(BOB, SyncRoom.Role.EDITOR);
        room.join(VERA, SyncRoom.Role.VIEWER);
        room.join(SAM, SyncRoom.Role.STAFF);
    }

    private SyncRoom.Intent<String> set(String cell, String value, long expectedRev, UUID actor, String key) {
        return new SyncRoom.Intent<>("room-1", actor, 0, cell, SyncRoom.OpKind.SET, value, expectedRev, key);
    }

    private SyncRoom.Intent<String> append(String value, UUID actor, String key) {
        return new SyncRoom.Intent<>("room-1", actor, 0, "log", SyncRoom.OpKind.APPEND, value, -1, key);
    }

    @Test
    void occSecondWriterAtSameRevisionRejectedStale() {
        var first = assertInstanceOf(ApplyResult.Applied.class, room.submit(set("title", "A", 0, ALICE, "k1")));
        assertEquals(1, first.seq());
        var loser = assertInstanceOf(ApplyResult.Rejected.class, room.submit(set("title", "B", 0, BOB, "k2")));
        assertEquals(ApplyResult.Reason.STALE_REV, loser.reason());
        assertEquals("A", room.snapshot().cells().get("title").current().orElseThrow());
        // Loser retries against the fresh revision and wins in order.
        assertInstanceOf(ApplyResult.Applied.class, room.submit(set("title", "B", 1, BOB, "k2-retry")));
        assertEquals("B", room.snapshot().cells().get("title").current().orElseThrow());
    }

    @Test
    void occConcurrentThreadsExactlyOneWins() throws Exception {
        room.declareCell("race", SyncRoom.CellPolicy.OCC);
        int threads = 8;
        List<UUID> actors = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            UUID u = UUID.randomUUID();
            actors.add(u);
            room.join(u, SyncRoom.Role.EDITOR);
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ApplyResult<String>>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int idx = i;
            futures.add(pool.submit(() -> {
                start.await();
                return room.submit(set("race", "v" + idx, 0, actors.get(idx), "race-" + idx));
            }));
        }
        start.countDown();
        int applied = 0;
        int stale = 0;
        for (Future<ApplyResult<String>> f : futures) {
            ApplyResult<String> r = f.get();
            if (r instanceof ApplyResult.Applied) {
                applied++;
            } else if (r instanceof ApplyResult.Rejected<?> rej && rej.reason() == ApplyResult.Reason.STALE_REV) {
                stale++;
            }
        }
        pool.shutdown();
        assertEquals(1, applied, "exactly one concurrent OCC writer wins");
        assertEquals(threads - 1, stale);
        assertEquals(1, room.cellRev("race"));
    }

    @Test
    void exclusiveLeaseBusyExpiryAndLeaveRelease() {
        assertInstanceOf(ApplyResult.Applied.class, room.submit(set("held", "x", 0, ALICE, "h1")));
        assertEquals(ALICE, room.leaseOwner("held").orElseThrow());
        var busy = assertInstanceOf(ApplyResult.Rejected.class, room.submit(set("held", "y", 0, BOB, "h2")));
        assertEquals(ApplyResult.Reason.CELL_BUSY, busy.reason());

        now.addAndGet(10_001); // lease TTL elapsed
        assertInstanceOf(ApplyResult.Applied.class, room.submit(set("held", "y", 0, BOB, "h3")));
        assertEquals(BOB, room.leaseOwner("held").orElseThrow());

        room.leave(BOB); // disconnect releases
        assertTrue(room.leaseOwner("held").isEmpty());
        assertInstanceOf(ApplyResult.Applied.class, room.submit(set("held", "z", 0, ALICE, "h4")));
    }

    @Test
    void appendsCommuteAndIdempotentReplayAppliesOnce() {
        var a1 = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "a1")));
        var replay = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "a1")));
        assertTrue(replay.replayed());
        assertEquals(a1.seq(), replay.seq());
        assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m2", BOB, "b1")));
        assertEquals(List.of("m1", "m2"), room.snapshot().cells().get("log").appended(),
                "duplicate delivery must not double-append");
        assertEquals(2, room.committedSeqs().size());
    }

    @Test
    void rolePhaseAndRoomCloseRejectionsReplayStillAnswered() {
        var forbidden = assertInstanceOf(ApplyResult.Rejected.class, room.submit(set("title", "x", 0, VERA, "v1")));
        assertEquals(ApplyResult.Reason.FORBIDDEN, forbidden.reason());

        var unknown = assertInstanceOf(ApplyResult.Rejected.class, room.submit(set("nope", "x", 0, ALICE, "u1")));
        assertEquals(ApplyResult.Reason.INVARIANT, unknown.reason());

        room.setPhaseOpen(false);
        var phased = assertInstanceOf(ApplyResult.Rejected.class, room.submit(append("late", ALICE, "p1")));
        assertEquals(ApplyResult.Reason.PHASE_CLOSED, phased.reason());
        room.setPhaseOpen(true);

        var ok = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("early", ALICE, "keep")));
        room.close();
        var closed = assertInstanceOf(ApplyResult.Rejected.class, room.submit(append("after", ALICE, "p2")));
        assertEquals(ApplyResult.Reason.ROOM_CLOSED, closed.reason());
        var replayAfterClose = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("early", ALICE, "keep")));
        assertTrue(replayAfterClose.replayed());
        assertEquals(ok.seq(), replayAfterClose.seq());
    }

    @Test
    void presenceIsEphemeralExcludedFromRevisionAndLog() {
        room.submit(append("m1", ALICE, "a1"));
        long revBefore = room.revision();
        int logBefore = room.committedSeqs().size();

        var ephemeral = assertInstanceOf(ApplyResult.Applied.class,
                room.submit(new SyncRoom.Intent<>("room-1", ALICE, 0, "hover",
                        SyncRoom.OpKind.SET, null, -1, "pres-1")));
        assertTrue(ephemeral.ephemeral());
        assertEquals(revBefore, room.revision(), "presence must not advance room revision");
        assertEquals(logBefore, room.committedSeqs().size(), "presence must not enter the commit log");

        assertTrue(room.updatePresence(VERA, "title")); // viewers may publish presence
        assertEquals("title", room.presenceOf(VERA).orElseThrow().viewingCellId());
        assertTrue(room.presenceRoster().stream().anyMatch(p -> p.actor().equals(VERA)));

        now.addAndGet(5_001); // presence TTL elapsed
        assertTrue(room.presenceOf(VERA).isEmpty());
        assertTrue(room.presenceRoster().isEmpty());

        room.updatePresence(BOB, "title");
        room.leave(BOB);
        assertTrue(room.presenceOf(BOB).isEmpty(), "leave purges presence immediately");
    }

    @Test
    void staffUndoIsCompensatingCommitEditorUndoForbidden() {
        var set1 = assertInstanceOf(ApplyResult.Applied.class, room.submit(set("title", "A", 0, ALICE, "k1")));
        var app1 = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "a1")));

        var editorUndo = assertInstanceOf(ApplyResult.Rejected.class, room.undo(BOB, set1.seq(), "undo-1"));
        assertEquals(ApplyResult.Reason.FORBIDDEN, editorUndo.reason());

        var undoSet = assertInstanceOf(ApplyResult.Applied.class, room.undo(SAM, set1.seq(), "undo-2"));
        assertTrue(undoSet.seq() > set1.seq(), "undo is a new commit, not a rewrite");
        assertTrue(room.snapshot().cells().get("title").current().isEmpty(), "SET undone to prior absent value");

        var doubleUndo = assertInstanceOf(ApplyResult.Rejected.class, room.undo(SAM, set1.seq(), "undo-3"));
        assertEquals(ApplyResult.Reason.INVARIANT, doubleUndo.reason());

        assertInstanceOf(ApplyResult.Applied.class, room.undo(SAM, app1.seq(), "undo-4"));
        assertEquals(List.of(), room.snapshot().cells().get("log").appended(), "APPEND undone by compensation");
    }

    @Test
    void lateJoinerSnapshotReflectsCurrentState() {
        room.submit(set("title", "A", 0, ALICE, "k1"));
        room.submit(append("m1", BOB, "b1"));
        UUID late = UUID.randomUUID();
        room.join(late, SyncRoom.Role.VIEWER);
        var snap = room.snapshot();
        assertEquals(room.revision(), snap.revision());
        assertEquals("A", snap.cells().get("title").current().orElseThrow());
        assertEquals(List.of("m1"), snap.cells().get("log").appended());
        assertTrue(room.roster().contains(late));
    }

    // --- M7 retained-key TTL (fake clock via the injected AtomicLong) ---

    @Test
    void outcomeReplayWithinTtlDoesNotReexecute() {
        var first = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "ttl-1")));
        assertFalse(first.replayed());
        now.addAndGet(SyncRoom.OUTCOME_TTL_MILLIS - 1); // age TTL-1ms: still retained
        var replay = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "ttl-1")));
        assertTrue(replay.replayed(), "within TTL the stored outcome replays");
        assertEquals(first.seq(), replay.seq());
        assertEquals(List.of("m1"), room.snapshot().cells().get("log").appended(), "replay never re-executes");
        assertEquals(1, room.committedSeqs().size());
        assertEquals(0, room.expiredOutcomeCount());
    }

    @Test
    void outcomeExpiresAfterTtlAndReexecutes() {
        var first = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "ttl-exp")));
        now.addAndGet(SyncRoom.OUTCOME_TTL_MILLIS + 1); // age TTL+1ms from store time: expired = absent
        var again = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "ttl-exp")));
        assertFalse(again.replayed(), "expired outcome re-executes");
        assertTrue(again.seq() > first.seq());
        assertEquals(List.of("m1", "m1"), room.snapshot().cells().get("log").appended());
        assertEquals(1, room.expiredOutcomeCount(), "expiry observable via counter");
    }

    @Test
    void outcomeReplayDoesNotExtendTtl() {
        var first = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "ttl-slide")));
        now.addAndGet(SyncRoom.OUTCOME_TTL_MILLIS - 1);
        var replay = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "ttl-slide")));
        assertTrue(replay.replayed());
        assertEquals(first.seq(), replay.seq());
        now.addAndGet(2); // TTL+1ms from STORE time, only 2ms after the replay touch
        var again = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "ttl-slide")));
        assertFalse(again.replayed(), "replay must not slide the absolute TTL");
        assertEquals(2, room.snapshot().cells().get("log").appended().size());
    }

    @Test
    void outcomeSurvivesLeaveWithinTtl() {
        var first = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "leave-1")));
        room.leave(ALICE); // disconnect/relog: presence+leases go, outcomes stay (actor-keyed)
        room.join(ALICE, SyncRoom.Role.EDITOR);
        now.addAndGet(60_000); // 1 minute later, well within TTL
        var replay = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("m1", ALICE, "leave-1")));
        assertTrue(replay.replayed(), "retained outcome survives leave() within TTL");
        assertEquals(first.seq(), replay.seq());
        assertEquals(1, room.snapshot().cells().get("log").appended().size());
    }

    @Test
    void outcomeCapEvictsEldestBeyond4096() {
        int cap = SyncRoom.MAX_OUTCOMES;
        ApplyResult.Applied first = null;
        for (int i = 0; i < cap; i++) {
            var r = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("v" + i, ALICE, "cap-" + i)));
            if (i == 0) first = r;
            if (i == cap - 1) assertEquals(cap, room.retainedOutcomeCount());
        }
        // Most-recent key still replays (no eviction before the cap).
        var recent = assertInstanceOf(ApplyResult.Applied.class,
                room.submit(append("v" + (cap - 1), ALICE, "cap-" + (cap - 1))));
        assertTrue(recent.replayed());
        // One more distinct key evicts the eldest (cap-0, least recently used).
        assertInstanceOf(ApplyResult.Applied.class, room.submit(append("extra", ALICE, "cap-extra")));
        assertEquals(cap, room.retainedOutcomeCount(), "cap holds after eldest eviction");
        var evicted = assertInstanceOf(ApplyResult.Applied.class, room.submit(append("v0", ALICE, "cap-0")));
        assertFalse(evicted.replayed(), "eldest outcome evicted at cap: re-executes");
        assertTrue(evicted.seq() > first.seq());
        assertEquals(0, room.expiredOutcomeCount(), "cap eviction is not expiry");
    }
}

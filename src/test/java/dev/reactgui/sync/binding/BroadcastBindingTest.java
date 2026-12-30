package dev.reactgui.sync.binding;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T1/T2/T3 binding pins: same-batch broadcast to all live viewers, late-joiner
 * current-state render, derived membership (no parallel registry), per-viewer
 * failure isolation.
 */
class BroadcastBindingTest {

    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID C = UUID.fromString("00000000-0000-0000-0000-00000000000c");

    record Board(String phase, Map<UUID, String> own) {
    }

    private static Board board(String phase) {
        return new Board(phase, Map.of(A, "spots-A", B, "spots-B", C, "spots-C"));
    }

    @Test
    void derivedBroadcastPatchesAllLiveViewersInSameTickBatch() {
        FakeModelSource<Board> model = new FakeModelSource<>(board("BETTING"));
        MutableViewerSource viewers = new MutableViewerSource();
        viewers.set("board", Set.of(A, B));
        RecordingSink<String> sink = new RecordingSink<>();
        DerivedBroadcast<Board, String> binding = new DerivedBroadcast<>(model, "board",
                (viewer, s) -> s.phase() + "/" + s.own().getOrDefault(viewer, "-"), sink, viewers);

        binding.flush();
        assertEquals(1, sink.count(A));
        assertEquals(1, sink.count(B));
        assertEquals("BETTING/spots-A", sink.last(A));
        assertEquals("BETTING/spots-B", sink.last(B));

        // Burst: 3 commits, no flush in between -> exactly one more apply each, latest revision.
        model.publish(board("REVEAL-1"));
        model.publish(board("REVEAL-2"));
        long rev3 = model.publish(board("SETTLED"));
        ProjectionBinding.FlushReport report = binding.flush();

        assertEquals(2, report.applied());
        assertEquals(rev3, report.revision());
        assertEquals(2, sink.count(A));
        assertEquals(2, sink.count(B));
        assertEquals("SETTLED/spots-A", sink.last(A));
        assertEquals("SETTLED/spots-B", sink.last(B));
        assertEquals(rev3, sink.lastRevision(A));
        assertEquals(rev3, sink.lastRevision(B));
        binding.close();
    }

    @Test
    void lateJoinerGetsCurrentSnapshotOnceNoBacklog() {
        FakeModelSource<Board> model = new FakeModelSource<>(board("BETTING"));
        MutableViewerSource viewers = new MutableViewerSource();
        viewers.set("board", Set.of(A, B));
        RecordingSink<String> sink = new RecordingSink<>();
        DerivedBroadcast<Board, String> binding = new DerivedBroadcast<>(model, "board",
                (viewer, s) -> s.phase() + "/" + s.own().getOrDefault(viewer, "-"), sink, viewers);
        binding.flush();

        model.publish(board("REVEAL-1"));
        model.publish(board("REVEAL-2"));
        long rev = model.publish(board("REVEAL-3"));
        binding.flush();
        int aBefore = sink.count(A);
        int bBefore = sink.count(B);

        viewers.set("board", Set.of(A, B, C)); // C late-joins mid-round
        binding.flush();

        assertEquals(1, sink.count(C));
        assertEquals("REVEAL-3/spots-C", sink.last(C));
        assertEquals(rev, sink.lastRevision(C));
        assertEquals(aBefore, sink.count(A), "existing viewers untouched by late join");
        assertEquals(bBefore, sink.count(B));
        binding.close();
    }

    @Test
    void departedViewerDroppedByDerivedMembership() {
        FakeModelSource<Board> model = new FakeModelSource<>(board("BETTING"));
        MutableViewerSource viewers = new MutableViewerSource();
        viewers.set("board", Set.of(A, B));
        RecordingSink<String> sink = new RecordingSink<>();
        DerivedBroadcast<Board, String> binding = new DerivedBroadcast<>(model, "board",
                (viewer, s) -> s.phase(), sink, viewers);
        binding.flush();
        assertTrue(binding.isSubscribed(B));

        viewers.set("board", Set.of(A)); // B navigated away / quit: session filter no longer yields B
        model.publish(board("REVEAL-1"));
        binding.flush();

        assertFalse(binding.isSubscribed(B));
        assertEquals(1, sink.count(B), "departed viewer receives nothing further");
        assertEquals(2, sink.count(A));
        binding.close();
    }

    @Test
    void renderFailureIsIsolatedAndRetriedNextBatch() {
        FakeModelSource<Board> model = new FakeModelSource<>(board("BETTING"));
        MutableViewerSource viewers = new MutableViewerSource();
        viewers.set("board", Set.of(A, B));
        RecordingSink<String> sink = new RecordingSink<>();
        AtomicBoolean failB = new AtomicBoolean(false);
        DerivedBroadcast<Board, String> binding = new DerivedBroadcast<>(model, "board",
                (viewer, s) -> {
                    if (failB.get() && viewer.equals(B)) {
                        throw new IllegalStateException("boom");
                    }
                    return s.phase();
                }, sink, viewers);
        binding.flush();
        long bRevBefore = binding.appliedRevision(B);

        failB.set(true);
        model.publish(board("REVEAL-1"));
        ProjectionBinding.FlushReport report = binding.flush();
        assertEquals(1, report.applied());
        assertEquals(1, report.failed());
        assertEquals(bRevBefore, binding.appliedRevision(B), "failed viewer revision not advanced");
        assertTrue(binding.lastFailure(B).isPresent());
        assertEquals(2, sink.count(A), "healthy viewer still patched in same batch");

        failB.set(false);
        ProjectionBinding.FlushReport retry = binding.flush(); // no new commit: dirty retained
        assertEquals(0, retry.failed());
        assertEquals("REVEAL-1", sink.last(B));
        assertTrue(binding.lastFailure(B).isEmpty());
        binding.close();
    }

    @Test
    void identicalBroadcastAppliesSameProjectionInstanceToAll() {
        FakeModelSource<Board> model = new FakeModelSource<>(board("BETTING"));
        MutableViewerSource viewers = new MutableViewerSource();
        viewers.set("board", Set.of(A, B));
        RecordingSink<String> sink = new RecordingSink<>();
        IdenticalBroadcast<Board, String> binding = new IdenticalBroadcast<>(model, "board",
                s -> new String(s.phase()), sink, viewers);
        binding.flush();
        assertSame(sink.last(A), sink.last(B), "T2: one shared projection instance for all viewers");

        model.publish(board("REVEAL-1"));
        model.publish(board("REVEAL-2"));
        binding.flush();
        assertEquals(2, sink.count(A));
        assertEquals(2, sink.count(B));
        assertSame(sink.last(A), sink.last(B));
        binding.close();
    }

    @Test
    void privateBindingAdmitsOnlyOwner() {
        FakeModelSource<Board> model = new FakeModelSource<>(board("BETTING"));
        RecordingSink<String> sink = new RecordingSink<>();
        PrivateBinding<Board, String> binding = new PrivateBinding<>(model, A,
                (viewer, s) -> s.phase() + "/" + s.own().getOrDefault(viewer, "-"), sink);
        binding.flush();
        assertEquals(1, sink.count(A));
        assertEquals(0, sink.count(B));

        model.publish(board("REVEAL-1"));
        binding.flush();
        assertEquals(2, sink.count(A));
        assertEquals(0, sink.count(B));
        assertThrows(IllegalArgumentException.class, () -> binding.join(B));
        binding.close();
    }
}

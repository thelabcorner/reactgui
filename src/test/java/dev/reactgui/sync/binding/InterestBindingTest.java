package dev.reactgui.sync.binding;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T5 pins: interest filtering (skip-but-advance), resync-on-gap accounting. */
class InterestBindingTest {

    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    record State(Map<UUID, String> slice) {
    }

    @Test
    void uninterestedViewerSkippedButRevisionAdvances() {
        FakeModelSource<State> model = new FakeModelSource<>(new State(Map.of(A, "a1")));
        MutableViewerSource viewers = new MutableViewerSource();
        viewers.set("topic", Set.of(A, B));
        RecordingSink<String> sink = new RecordingSink<>();
        InterestBinding<State, String> binding = new InterestBinding<>(model, "topic",
                (viewer, s) -> Optional.ofNullable(s.slice().get(viewer)), sink, viewers, 0);
        binding.flush();
        assertEquals(1, sink.count(A));
        assertEquals(0, sink.count(B), "B has no slice -> no apply");
        assertEquals(model.revision(), binding.appliedRevision(B), "skipped revision still advances (no delta owed)");

        model.publish(new State(Map.of(A, "a2", B, "b1")));
        ProjectionBinding.FlushReport report = binding.flush();
        assertEquals(2, report.applied());
        assertEquals("b1", sink.last(B));
        binding.close();
    }

    @Test
    void gapBeyondWindowCountsResync() {
        FakeModelSource<State> model = new FakeModelSource<>(new State(Map.of(A, "a0")));
        MutableViewerSource viewers = new MutableViewerSource();
        viewers.set("topic", Set.of(A));
        RecordingSink<String> sink = new RecordingSink<>();
        InterestBinding<State, String> binding = new InterestBinding<>(model, "topic",
                (viewer, s) -> Optional.ofNullable(s.slice().get(viewer)), sink, viewers, 2);
        binding.flush(); // applied rev 0
        assertEquals(0, binding.resyncCount(A));

        Map<UUID, String> slice = new HashMap<>();
        for (int i = 1; i <= 5; i++) {
            slice.put(A, "a" + i);
            model.publish(new State(Map.copyOf(slice)));
        }
        ProjectionBinding.FlushReport report = binding.flush(); // rev 5, lag 5 > window 2
        assertEquals(1, report.resyncs());
        assertEquals(1, binding.resyncCount(A));
        assertEquals("a5", sink.last(A), "resync renders latest snapshot, never stale backlog steps");
        assertEquals(2, sink.count(A), "burst coalesced to one apply despite gap");
        binding.close();
    }

    @Test
    void smallLagDoesNotResync() {
        FakeModelSource<State> model = new FakeModelSource<>(new State(Map.of(A, "a0")));
        MutableViewerSource viewers = new MutableViewerSource();
        viewers.set("topic", Set.of(A));
        RecordingSink<String> sink = new RecordingSink<>();
        InterestBinding<State, String> binding = new InterestBinding<>(model, "topic",
                (viewer, s) -> Optional.ofNullable(s.slice().get(viewer)), sink, viewers, 2);
        binding.flush();
        model.publish(new State(Map.of(A, "a1")));
        model.publish(new State(Map.of(A, "a2")));
        ProjectionBinding.FlushReport report = binding.flush(); // lag 2 == window: no resync
        assertEquals(0, report.resyncs());
        assertTrue(binding.resyncCount(A) == 0);
        binding.close();
    }
}

package dev.reactgui.sync.binding;

import dev.reactgui.store.InMemoryObservableStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pins the store→binding adapter seam against the real InMemoryObservableStore. */
class StoreModelSourceTest {

    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");

    @Test
    void delegatesSnapshotRevisionAndCommitCallbacks() throws Exception {
        InMemoryObservableStore<String> store = new InMemoryObservableStore<>("a");
        StoreModelSource<String> source = new StoreModelSource<>(store);
        assertEquals("a", source.snapshot());
        assertEquals(0, source.revision());

        List<Long> seen = new CopyOnWriteArrayList<>();
        AutoCloseable sub = source.subscribe(seen::add);
        store.publish(s -> "b");
        assertEquals("b", source.snapshot());
        assertEquals(1, source.revision());
        assertTrue(seen.contains(1L), "commit callback fired with new revision, got " + seen);

        sub.close();
        int afterClose = seen.size();
        store.publish(s -> "c");
        assertEquals(afterClose, seen.size(), "closed subscription receives no further callbacks");
    }

    @Test
    void bindingOverRealStoreAppliesOnFlush() {
        InMemoryObservableStore<String> store = new InMemoryObservableStore<>("BETTING");
        StoreModelSource<String> source = new StoreModelSource<>(store);
        MutableViewerSource viewers = new MutableViewerSource();
        viewers.set("board", Set.of(A));
        RecordingSink<String> sink = new RecordingSink<>();
        DerivedBroadcast<String, String> binding = new DerivedBroadcast<>(source, "board",
                (viewer, s) -> s + "-drawn", sink, viewers);
        binding.flush();
        assertEquals("BETTING-drawn", sink.last(A));

        store.publish(s -> "REVEALED");
        binding.flush();
        assertEquals("REVEALED-drawn", sink.last(A));
        assertEquals(1, sink.lastRevision(A));
        binding.close();
    }
}

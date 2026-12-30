package dev.reactgui.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Store acceptance tests (contracts/api-v1 §1): burst coalescing to one
 * patch pass, selector isolation between viewers, late-subscriber delivery,
 * level-triggered equality gate, batch-as-one-commit, urgent lane guard,
 * throttled lane latest-wins, retired-owner cleanup, failure non-wedging.
 */
class ObservableStoreTest {

    record State(long a, long b) {
        State withA(long v) { return new State(v, b); }
        State withB(long v) { return new State(a, v); }
    }

    private static InMemoryObservableStore<State> freshStore() {
        return new InMemoryObservableStore<>(new State(0, 0));
    }

    @Test
    void burstCoalescesToOnePatchPass() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        store.subscribe(State::a, sched, delivered::add);

        for (long i = 1; i <= 100; i++) { final long v = i; store.publish(s -> s.withA(v)); }
        assertTrue(delivered.isEmpty(), "nothing delivered before the tick");

        sched.tick();
        assertEquals(List.of(100L), delivered, "100 commits in one tick window => exactly one patch pass, latest value");

        sched.tick();
        assertEquals(List.of(100L), delivered, "no duplicate delivery on later ticks");
    }

    @Test
    void selectorIsolatedViewersUnaffectedByUnrelatedSlices() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> aSeen = new ArrayList<>();
        List<Long> bSeen = new ArrayList<>();
        store.subscribe(State::a, sched, aSeen::add); // viewer A watches slice a only
        store.subscribe(State::b, sched, bSeen::add); // viewer B watches slice b only

        sched.tick(); // initial deliveries
        assertEquals(List.of(0L), aSeen);
        assertEquals(List.of(0L), bSeen);

        for (long i = 1; i <= 5; i++) { final long v = i * 10; store.publish(s -> s.withB(v)); }
        sched.tick();
        assertEquals(List.of(0L), aSeen, "unrelated slice b commits never reach viewer A");
        assertEquals(List.of(0L, 50L), bSeen, "viewer B coalesces its burst to the latest b");

        store.publish(s -> s.withA(7));
        sched.tick();
        assertEquals(List.of(0L, 7L), aSeen);
        assertEquals(List.of(0L, 50L), bSeen, "viewer B unaffected by slice a");
    }

    @Test
    void lateSubscriberImmediatelyReceivesCurrentState() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        store.publish(s -> s.withA(41));
        store.publish(s -> s.withA(42));

        List<Long> delivered = new ArrayList<>();
        store.subscribe(State::a, sched, delivered::add); // subscribes AFTER the commits
        assertTrue(delivered.isEmpty(), "delivery is tick-scheduled, not synchronous");

        sched.tick();
        assertEquals(List.of(42L), delivered, "late subscriber gets current state on first flush, no publish needed");
    }

    @Test
    void levelTriggeredGateSkipsReturnToSameValue() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        store.subscribe(State::a, sched, delivered::add);
        sched.tick();
        assertEquals(List.of(0L), delivered);

        store.publish(s -> s.withA(9));
        store.publish(s -> s.withA(0)); // back to delivered value within the same window
        sched.tick();
        assertEquals(List.of(0L), delivered, "A->B->A in one burst renders zero times (no edge-trigger wedge)");
    }

    @Test
    void derivedSliceEqualityGatesRawChanges() {
        // PermissionSync analogue: raw ELO ticks do not invalidate; derived tier does.
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> tiers = new ArrayList<>();
        store.subscribe(s -> s.a() / 10, sched, tiers::add);
        sched.tick();
        for (long raw = 1; raw < 10; raw++) { final long v = raw; store.publish(s -> s.withA(v)); }
        sched.tick();
        assertEquals(List.of(0L), tiers, "raw changes within the same derived bucket deliver nothing");
        store.publish(s -> s.withA(10));
        sched.tick();
        assertEquals(List.of(0L, 1L), tiers);
    }

    @Test
    void batchIsOneCommitAndRollsBackOnThrow() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        store.subscribe(State::a, sched, delivered::add);
        sched.tick();

        long rev0 = store.revision();
        store.batch(() -> {
            store.publish(s -> s.withA(1));
            assertEquals(0L, store.snapshot().a(), "staged publishes are invisible until batch commit");
            store.publish(s -> s.withA(2));
            store.publish(s -> s.withA(3));
        });
        assertEquals(rev0 + 1, store.revision(), "batch = exactly one commit");
        sched.tick();
        assertEquals(List.of(0L, 3L), delivered);

        RuntimeException boom = new RuntimeException("tx rollback");
        assertThrows(RuntimeException.class, () -> store.batch(() -> {
            store.publish(s -> s.withA(99));
            throw boom;
        }));
        assertEquals(rev0 + 1, store.revision(), "failed batch commits nothing (fail-closed)");
        assertEquals(3L, store.snapshot().a());
        sched.tick();
        assertEquals(List.of(0L, 3L), delivered, "rolled-back batch never invalidates");
    }

    @Test
    void revisionMonotonicAndSnapshotReferentiallyStable() {
        InMemoryObservableStore<State> store = freshStore();
        State s0 = store.snapshot();
        assertSame(s0, store.snapshot());
        assertEquals(0L, store.revision());

        store.publish(s -> s); // identity bailout
        assertEquals(0L, store.revision(), "identity publish is a no-op");
        assertSame(s0, store.snapshot());

        store.publish(s -> s.withA(1));
        store.publish(s -> s.withA(1)); // equal value, new record: still a commit (+1)
        assertEquals(2L, store.revision());
    }

    @Test
    void markingSubscriptionFiresOnDirtyOnlyForItsSlice() {
        InMemoryObservableStore<State> store = freshStore();
        AtomicInteger dirty = new AtomicInteger();
        Subscription<State, Long> sub = store.subscribe(State::a, dirty::incrementAndGet);
        assertEquals(1, dirty.get(), "initial dirty signal at subscribe");

        store.publish(s -> s.withB(5));
        assertEquals(1, dirty.get(), "unrelated slice does not mark");

        store.publish(s -> s.withA(5));
        assertEquals(2, dirty.get());
        assertEquals(5L, sub.latest());

        sub.close();
        store.publish(s -> s.withA(6));
        assertEquals(2, dirty.get(), "closed subscription never fires again");
    }

    @Test
    void closeStopsDeliveriesAndIsIdempotent() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        Subscription<State, Long> sub = store.subscribe(State::a, sched, delivered::add);
        sched.tick();
        sub.close();
        sub.close(); // idempotent
        assertTrue(sub.isClosed());

        store.publish(s -> s.withA(3));
        sched.runUntilIdle(3);
        assertEquals(List.of(0L), delivered);
        assertEquals(0, sched.pendingCount());
    }

    @Test
    void flushNowRequiresOwnerThreadAndCoalesces() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        Subscription<State, Long> sub = store.subscribe(State::a, sched, delivered::add);
        sched.tick();
        store.publish(s -> s.withA(4));

        sched.setOwnerThread(false);
        assertThrows(IllegalStateException.class, sub::flushNow, "off-thread flushNow must refuse");
        assertEquals(List.of(0L), delivered);

        sched.setOwnerThread(true);
        sub.flushNow(); // urgent lane: synchronous, cancels the scheduled flush
        assertEquals(List.of(0L, 4L), delivered);
        sched.tick();
        assertEquals(List.of(0L, 4L), delivered, "cancelled scheduled flush does not double-deliver");
    }

    @Test
    void throttledLaneIsLatestWinsAndNeverDrops() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        store.subscribe(State::a, sched, new ObservableStore.DeliveryOptions(200), delivered::add);
        sched.tick(); // initial delivery at t=50
        assertEquals(List.of(0L), delivered);

        store.publish(s -> s.withA(1));
        store.publish(s -> s.withA(2));
        store.publish(s -> s.withA(3));
        sched.tick(); // t=100: inside 200ms window -> deferred, not dropped
        sched.tick(); // t=150
        assertEquals(List.of(0L), delivered, "throttled: no delivery inside the interval");

        sched.advanceMillis(200); // t=350: window elapsed
        assertEquals(List.of(0L, 3L), delivered, "latest value delivered once after the interval");
    }

    @Test
    void patchExceptionDoesNotWedgeSubscription() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        AtomicBoolean failNext = new AtomicBoolean(true);
        List<Long> delivered = new ArrayList<>();
        store.subscribe(State::a, sched, v -> {
            if (failNext.getAndSet(false)) throw new RuntimeException("render boom");
            delivered.add(v);
        });

        assertThrows(RuntimeException.class, sched::tick, "flush failure propagates to the scheduler");
        store.publish(s -> s.withA(8));
        sched.tick();
        assertEquals(List.of(8L), delivered, "next changed slice still delivers after a failed flush");
    }

    @Test
    void retiredOwnerClosesSubscription() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        Subscription<State, Long> sub = store.subscribe(State::a, sched, delivered::add);

        sched.retire(); // entity scheduler retired callback path
        assertTrue(sub.isClosed(), "retired callback unsubscribes the delivery");
        assertTrue(delivered.isEmpty());

        store.publish(s -> s.withA(1)); // store itself unaffected
        assertEquals(1L, store.snapshot().a());
    }

    @Test
    void concurrentPublishesSerializeRevisionOrder() throws Exception {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        store.subscribe(State::a, sched, delivered::add);

        int threads = 4, perThread = 250;
        try (var exec = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                futures.add(exec.submit(() -> {
                    for (int i = 0; i < perThread; i++) store.publish(s -> s.withA(s.a() + 1));
                    return null;
                }));
            }
            for (Future<?> f : futures) f.get();
        }
        assertEquals((long) threads * perThread, store.revision(), "every publish is exactly one commit");
        sched.tick();
        assertEquals(List.of((long) threads * perThread), delivered, "concurrent burst still coalesces to one pass");
        assertFalse(delivered.contains(0L));
    }
}

package dev.reactgui.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.reactgui.SubmitGuard;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Hardening proofs for the store lane (contracts/api-v1 §1/§6/§8):
 * burst coalescing with constant scheduler footprint, revision
 * monotonicity with skip-allowed delivery, publish-after-commit
 * fail-closed rollback, throttle latest-wins without dropping committed
 * state, inFlightGen clearing tied to applied flushes, submit replay
 * semantics (finally-release + idempotent retry), and the
 * no-BukkitScheduler source invariant.
 */
class StoreHardeningTest {

    record State(long a, long b) {
        State withA(long v) { return new State(v, b); }
    }

    private static InMemoryObservableStore<State> freshStore() {
        return new InMemoryObservableStore<>(new State(0, 0));
    }

    // ---------------------------------------------------------------- coalescing + O(1) footprint

    @Test
    void burstIsOneDeliveryWithConstantPendingFootprint() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        store.subscribe(State::a, sched, delivered::add);

        // Two sessions on the same store (separate schedulers): each coalesces independently.
        ManualTickScheduler sched2 = new ManualTickScheduler();
        List<Long> delivered2 = new ArrayList<>();
        store.subscribe(State::a, sched2, delivered2::add);

        for (long i = 1; i <= 10_000; i++) {
            final long v = i;
            store.publish(s -> s.withA(v));
            if (i == 1 || i == 2 || i == 100 || i == 10_000) {
                assertEquals(1, sched.pendingCount(),
                        "pending flush tasks stay constant (O(1) memory) at publish #" + i);
            }
        }
        assertEquals(10_000L, store.revision());
        assertTrue(delivered.isEmpty() && delivered2.isEmpty(), "no render before the tick");

        sched.tick();
        sched2.tick();
        assertEquals(List.of(10_000L), delivered, "<= 1 render per session per batch window");
        assertEquals(List.of(10_000L), delivered2);
    }

    @Test
    void revisionIsMonotonicAndDeliveryMaySkipIntermediates() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        Subscription<State, Long> sub = store.subscribe(State::a, sched, delivered::add);

        long prev = store.revision();
        for (long i = 1; i <= 5; i++) {
            final long v = i;
            store.publish(s -> s.withA(v));
            long now = store.revision();
            assertEquals(prev + 1, now, "revision increments by exactly 1 per commit");
            prev = now;
        }
        sched.tick();
        assertEquals(List.of(5L), delivered, "intermediate revisions 1..4 skipped, never delivered out of order");
        assertEquals(5L, sub.lastDeliveredRevision());
        assertEquals(5L, sub.lastDelivered().orElseThrow());
    }

    @Test
    void repeatedABACyclesDeliverOnlyOnNetChangePerWindow() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        store.subscribe(State::a, sched, delivered::add);
        sched.tick(); // initial 0
        assertEquals(List.of(0L), delivered);

        store.publish(s -> s.withA(1));
        store.publish(s -> s.withA(0));
        sched.tick();
        assertEquals(List.of(0L), delivered, "window 0->1->0: zero renders");

        store.publish(s -> s.withA(5));
        sched.tick();
        assertEquals(List.of(0L, 5L), delivered, "window ->5: one render");

        store.publish(s -> s.withA(6));
        store.publish(s -> s.withA(5));
        sched.tick();
        assertEquals(List.of(0L, 5L), delivered, "window 5->6->5: zero renders, level-triggered");
    }

    // ---------------------------------------------------------------- publish-after-commit / rollback

    @Test
    void publishAfterCommitPublishesOnlyWhenTxCompletes() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        store.subscribe(State::a, sched, delivered::add);
        sched.tick();

        Set<String> ledger = new HashSet<>(); // fake transactional ledger
        long rev0 = store.revision();

        // Failing tx: no publish, no revision bump, no invalidation (fail-closed).
        assertThrows(IllegalStateException.class, () -> store.publishAfterCommit(() -> {
            ledger.add("rolled-back");
            throw new IllegalStateException("tx rollback");
        }, s -> s.withA(99)));
        assertEquals(rev0, store.revision());
        assertEquals(0L, store.snapshot().a());
        sched.tick();
        assertEquals(List.of(0L), delivered, "rolled-back tx never renders");

        // Committing tx: publish lands exactly once after commit.
        store.publishAfterCommit(() -> ledger.add("committed"), s -> s.withA(7));
        assertEquals(rev0 + 1, store.revision());
        sched.tick();
        assertEquals(List.of(0L, 7L), delivered);
    }

    @Test
    void nestedBatchThrowRollsBackOuterBatchToo() {
        InMemoryObservableStore<State> store = freshStore();
        long rev0 = store.revision();
        assertThrows(RuntimeException.class, () -> store.batch(() -> {
            store.publish(s -> s.withA(1));
            store.batch(() -> {
                store.publish(s -> s.withA(2));
                throw new RuntimeException("inner failure");
            });
        }));
        assertEquals(rev0, store.revision(), "failed nested batch commits nothing at any level");
        assertEquals(0L, store.snapshot().a());
    }

    // ---------------------------------------------------------------- throttle: committed never dropped

    @Test
    void throttleDeliversLatestCommittedOncePerWindow() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        List<Long> delivered = new ArrayList<>();
        Subscription<State, Long> sub =
                store.subscribe(State::a, sched, new ObservableStore.DeliveryOptions(200), delivered::add);
        sched.tick(); // initial at t=50
        assertEquals(List.of(0L), delivered);

        for (long i = 1; i <= 50; i++) {
            final long v = i;
            store.publish(s -> s.withA(v));
        }
        long latestRev = store.revision();
        sched.tick();
        sched.tick();
        assertEquals(List.of(0L), delivered, "inside the throttle window: deferred, not dropped");

        sched.advanceMillis(500);
        assertEquals(List.of(0L, 50L), delivered, "latest committed state delivered exactly once after the window");
        assertEquals(latestRev, sub.lastDeliveredRevision(), "no committed revision is lost: delivery catches up to latest");
    }

    // ---------------------------------------------------------------- late subscriber (revision-pinned)

    @Test
    void lateSubscriberReceivesCurrentSliceAtCurrentRevision() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        for (long i = 1; i <= 7; i++) {
            final long v = i;
            store.publish(s -> s.withA(v));
        }
        List<Long> delivered = new ArrayList<>();
        Subscription<State, Long> sub = store.subscribe(State::a, sched, delivered::add);
        sched.tick();
        assertEquals(List.of(7L), delivered);
        assertEquals(7L, sub.lastDeliveredRevision());
    }

    // ---------------------------------------------------------------- inFlightGen clearing semantics

    @Test
    void inFlightClearsOnlyOnAppliedFlush() {
        ManualTickScheduler sched = new ManualTickScheduler();
        InMemoryObservableStore<State> store = freshStore();
        AtomicLong inFlightGen = new AtomicLong(0);
        AtomicInteger appliedFlushes = new AtomicInteger();
        // Session seam: patch completion == applied flush == may clear inFlightGen (contracts §1/§4).
        store.subscribe(State::a, sched, v -> {
            appliedFlushes.incrementAndGet();
            inFlightGen.set(0);
        });
        sched.tick(); // initial applied flush
        assertEquals(1, appliedFlushes.get());

        inFlightGen.set(1); // click submission begins
        store.publish(s -> s.withA(5));
        store.publish(s -> s.withA(0)); // back to delivered value: zero renders this window
        sched.tick();
        assertEquals(1, appliedFlushes.get(), "no applied flush => no clearing signal");
        assertEquals(1L, inFlightGen.get(), "inFlightGen stays set until an applied flush or close");

        store.publish(s -> s.withA(7));
        sched.tick();
        assertEquals(2, appliedFlushes.get());
        assertEquals(0L, inFlightGen.get(), "applied flush clears inFlightGen exactly once");
    }

    // ---------------------------------------------------------------- submit replay semantics (M7, ADR-0003)
    // Repinned from pre-M7 finally-release to retained-key TTL: completion
    // (success OR throw) retains (viewer,key) for 5 min; retry inside TTL
    // replays (false, never re-executes); in-flight state always clears.

    private static final java.util.UUID VIEWER = java.util.UUID.randomUUID();
    private static final java.util.UUID OTHER_VIEWER = java.util.UUID.randomUUID();

    @Test
    void submitReplayInsideActionIsAbsorbed() {
        SubmitGuard guard = new SubmitGuard();
        AtomicInteger runs = new AtomicInteger();
        AtomicBoolean innerResult = new AtomicBoolean(true);
        boolean outer = guard.trySubmit(VIEWER, "k1", () -> {
            runs.incrementAndGet();
            innerResult.set(guard.trySubmit(VIEWER, "k1", runs::incrementAndGet)); // replay while in flight
        });
        assertTrue(outer);
        assertFalse(innerResult.get(), "replayed submit with same key is absorbed while in flight");
        assertEquals(1, runs.get(), "action body ran exactly once: never double-applied");
        assertEquals(0, guard.inFlightCount(), "in-flight state cleared after completion (never wedged)");
        assertTrue(guard.isCompleted(VIEWER, "k1"), "completed key retained within TTL (M7)");
    }

    @Test
    void submitThrowAfterChargeRetainsKeyAndRetryReplaysWithinTtl() {
        AtomicLong clock = new AtomicLong(0);
        SubmitGuard guard = new SubmitGuard(clock::get);
        Set<String> charges = new HashSet<>(); // fake ledger keyed by submission key
        AtomicInteger bodyRuns = new AtomicInteger();

        assertThrows(IllegalStateException.class, () -> guard.trySubmit(VIEWER, "pay-1", () -> {
            bodyRuns.incrementAndGet();
            charges.add("pay-1"); // charge recorded...
            throw new IllegalStateException("charge ok, receipt failed"); // ...then the handler throws
        }));
        assertFalse(guard.isInFlight(VIEWER, "pay-1"), "in-flight always cleared (never wedged), even on throw");
        assertTrue(guard.isCompleted(VIEWER, "pay-1"), "M7: throw retains the completed key for the TTL window");

        boolean retried = guard.trySubmit(VIEWER, "pay-1", () -> {
            bodyRuns.incrementAndGet();
            charges.add("pay-1");
        });
        assertFalse(retried, "M7: retry inside TTL replays (false) instead of re-executing");
        assertEquals(1, bodyRuns.get(), "body never re-ran: no duplicate charge possible on retry");
        assertEquals(Set.of("pay-1"), charges, "exactly one charge for the idempotency key");
    }

    @Test
    void submitSuccessRetainsKeyWithinTtlAndScopesIndependently() {
        AtomicLong clock = new AtomicLong(0);
        SubmitGuard guard = new SubmitGuard(clock::get);
        AtomicInteger runs = new AtomicInteger();
        assertTrue(guard.trySubmit(VIEWER, "a", runs::incrementAndGet));
        assertFalse(guard.trySubmit(VIEWER, "a", runs::incrementAndGet),
                "M7: same (viewer,key) replays within TTL after success (not reusable until expiry)");
        assertTrue(guard.trySubmit(VIEWER, "b", runs::incrementAndGet), "distinct keys are independent");
        assertTrue(guard.trySubmit(OTHER_VIEWER, "a", runs::incrementAndGet),
                "same key under a different viewer is fully independent");
        assertEquals(3, runs.get());
        assertEquals(0, guard.inFlightCount());
        assertEquals(3, guard.completedCount(), "three completed keys retained");
    }

    @Test
    void submitReExecutesOnlyAfterTtlExpiry() {
        AtomicLong clock = new AtomicLong(0);
        SubmitGuard guard = new SubmitGuard(clock::get);
        AtomicInteger runs = new AtomicInteger();
        assertTrue(guard.trySubmit(VIEWER, "ttl-key", runs::incrementAndGet));

        long ttl = SubmitGuard.COMPLETED_TTL.toMillis();
        clock.set(ttl - 1);
        assertFalse(guard.trySubmit(VIEWER, "ttl-key", runs::incrementAndGet), "TTL-1ms: still replay");
        assertEquals(1, runs.get());

        clock.set(ttl); // absolute expiry: age >= TTL
        assertTrue(guard.trySubmit(VIEWER, "ttl-key", runs::incrementAndGet), "at TTL expiry the key may execute again");
        assertEquals(2, runs.get());
    }

    // ---------------------------------------------------------------- AC2: no BukkitScheduler in GUI path

    @Test
    void guiPathSourcesContainNoBukkitScheduler() throws IOException {
        Path root = Path.of("src/main/java/dev/reactgui");
        assertTrue(Files.isDirectory(root), "source root missing: " + root.toAbsolutePath());
        List<String> banned = List.of(
                "BukkitScheduler", "Bukkit.getScheduler", ".runTaskTimer(", ".runTaskLater(",
                "scheduleSyncRepeatingTask", ".runTaskAsynchronously(");
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                String stripped = stripComments(Files.readString(file));
                for (String token : banned) {
                    assertFalse(stripped.contains(token),
                            file.getFileName() + " must not use the banned global scheduler token: " + token);
                }
            }
        }
    }

    private static String stripComments(String source) {
        String noBlock = source.replaceAll("(?s)/\\*.*?\\*/", " ");
        StringBuilder out = new StringBuilder(noBlock.length());
        for (String line : noBlock.split("\n", -1)) {
            int idx = line.indexOf("//");
            out.append(idx >= 0 ? line.substring(0, idx) : line).append('\n');
        }
        return out.toString();
    }
}

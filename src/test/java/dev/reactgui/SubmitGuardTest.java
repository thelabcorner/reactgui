package dev.reactgui;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * M7 retained-key TTL pins (ADR-0002-components-qol Q31/M7; proposal
 * impl/m7-ttl-proposal): 5-min absolute (viewer,key) TTL, cap-4096 LRU lazy
 * purge, monotonic injectable clock, replay-not-reexecute within TTL,
 * observable post-TTL re-execution, quit-survival, cross-viewer isolation.
 */
class SubmitGuardTest {

    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    @Test
    void replayNotReexecuteWithinTtlOnSuccess() {
        AtomicLong now = new AtomicLong(1_000_000L);
        SubmitGuard guard = new SubmitGuard(now::get);
        AtomicInteger runs = new AtomicInteger();
        assertTrue(guard.trySubmit(A, "pay", runs::incrementAndGet));
        assertFalse(guard.trySubmit(A, "pay", runs::incrementAndGet), "within TTL: replay, no re-execution");
        assertEquals(1, runs.get());
        assertTrue(guard.isCompleted(A, "pay"));
        assertEquals(1, guard.completedCount());
    }

    @Test
    void throwRetainsKeyAndRetryReplaysNeverWedges() {
        AtomicLong now = new AtomicLong(0L);
        SubmitGuard guard = new SubmitGuard(now::get);
        AtomicInteger runs = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> guard.trySubmit(A, "pay", () -> {
            runs.incrementAndGet();
            throw new IllegalStateException("charge ok, receipt failed");
        }));
        assertFalse(guard.isInFlight(A, "pay"), "in-flight cleared in finally — never wedged");
        assertTrue(guard.isCompleted(A, "pay"), "throw still retains the key (ambiguous-failure safety)");
        assertFalse(guard.trySubmit(A, "pay", runs::incrementAndGet), "retry within TTL replays");
        assertEquals(1, runs.get());
    }

    @Test
    void ttlBoundaryExpiresAtExactlyTtl() {
        AtomicLong now = new AtomicLong(10_000L);
        SubmitGuard guard = new SubmitGuard(now::get);
        AtomicInteger runs = new AtomicInteger();
        assertTrue(guard.trySubmit(A, "k", runs::incrementAndGet)); // completes at t=10000
        now.set(10_000L + SubmitGuard.COMPLETED_TTL.toMillis() - 1);
        assertFalse(guard.trySubmit(A, "k", runs::incrementAndGet), "TTL-1ms: still retained");
        assertEquals(1, runs.get());
        now.set(10_000L + SubmitGuard.COMPLETED_TTL.toMillis());
        assertTrue(guard.trySubmit(A, "k", runs::incrementAndGet), "age >= TTL: expired, observable re-execution");
        assertEquals(2, runs.get());
    }

    @Test
    void crossViewerIsolationSameKeyIndependent() {
        SubmitGuard guard = new SubmitGuard(() -> 0L);
        AtomicInteger runs = new AtomicInteger();
        assertTrue(guard.trySubmit(A, "shared-key", runs::incrementAndGet));
        assertTrue(guard.trySubmit(B, "shared-key", runs::incrementAndGet),
                "same key under a different viewer is an independent submission");
        assertFalse(guard.trySubmit(A, "shared-key", runs::incrementAndGet), "A replays within TTL");
        assertFalse(guard.trySubmit(B, "shared-key", runs::incrementAndGet), "B replays within TTL");
        assertEquals(2, runs.get());
    }

    @Test
    void capEvictsEldestLruKeepsRecentlyAccessed() {
        SubmitGuard guard = new SubmitGuard(() -> 0L);
        AtomicInteger runs = new AtomicInteger();
        for (int i = 0; i < SubmitGuard.MAX_COMPLETED; i++) {
            assertTrue(guard.trySubmit(A, "k" + i, runs::incrementAndGet));
        }
        assertEquals(SubmitGuard.MAX_COMPLETED, guard.completedCount());
        // Touch k0 (replay attempt = access-order touch, timestamp unchanged): k0 becomes MRU.
        assertFalse(guard.trySubmit(A, "k0", runs::incrementAndGet));
        // Overflow insert evicts the eldest (k1), not the just-accessed k0.
        assertTrue(guard.trySubmit(A, "k-overflow", runs::incrementAndGet));
        assertEquals(SubmitGuard.MAX_COMPLETED, guard.completedCount());
        assertFalse(guard.trySubmit(A, "k0", runs::incrementAndGet), "recently accessed k0 retained");
        assertTrue(guard.trySubmit(A, "k1", runs::incrementAndGet), "eldest k1 evicted -> re-executable");
    }

    @Test
    void completedKeysSurviveQuitWithinTtl() {
        // SubmitGuard is listener/runtime-scoped (not session-scoped): there is
        // deliberately no quit/dispose hook. Simulate quit+relog by submitting
        // again from a fresh screen generation with the same (viewer,key).
        AtomicLong now = new AtomicLong(0L);
        SubmitGuard guard = new SubmitGuard(now::get);
        AtomicInteger runs = new AtomicInteger();
        assertTrue(guard.trySubmit(A, "pay", runs::incrementAndGet));
        // --- player quits, relogs, reopens (new session/generation) ---
        assertFalse(guard.trySubmit(A, "pay", runs::incrementAndGet),
                "retry after relog within TTL still replays — never re-executes");
        assertEquals(1, runs.get());
    }

    @Test
    void expiredReexecutionIsObservableViaCounter() {
        AtomicLong now = new AtomicLong(0L);
        SubmitGuard guard = new SubmitGuard(now::get);
        AtomicInteger runs = new AtomicInteger();
        assertTrue(guard.trySubmit(A, "k", runs::incrementAndGet));
        assertFalse(guard.trySubmit(A, "k", runs::incrementAndGet), "within TTL: replay");
        assertEquals(0, guard.expiredReexecutionCount(), "replays do not count as expired re-executions");
        now.set(SubmitGuard.COMPLETED_TTL.toMillis());
        assertTrue(guard.trySubmit(A, "k", runs::incrementAndGet), "at TTL: expired, re-executes");
        assertEquals(1, guard.expiredReexecutionCount(), "post-TTL re-execution is observable");
        assertEquals(2, runs.get());
    }

    @Test
    void legacyUnscopedApiDelegatesToSentinelScope() {
        SubmitGuard guard = new SubmitGuard(() -> 0L);
        AtomicInteger runs = new AtomicInteger();
        assertTrue(guard.trySubmit("legacy", runs::incrementAndGet));
        assertFalse(guard.trySubmit("legacy", runs::incrementAndGet), "legacy path also retains within TTL");
        assertEquals(1, runs.get());
        assertFalse(guard.isInFlight("legacy"));
    }
}

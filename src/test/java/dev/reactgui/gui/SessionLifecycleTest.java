package dev.reactgui.gui;

import dev.reactgui.Binding;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure state-machine pins for the session/navigation lifecycle
 * (contracts/api-v1 §4; sessions research T1–T10; incidents I4).
 * Simulates SessionManager's deferred task steps without a server:
 * beginNavigate → transitioning window (F1 synchronously fired predecessor
 * close) → completeOpen. MockBukkit is unverified on 26.3, so the Bukkit
 * adapter stays a thin shell over this tested core.
 */
class SessionLifecycleTest {

    static final class FakeScreen implements GuiScreen {
        private final String id;
        private final UUID owner;
        private long generation;
        private boolean retired;
        private boolean locationBound;

        FakeScreen(String id, UUID owner) { this.id = id; this.owner = owner; }

        @Override public String screenId() { return id; }
        @Override public UUID ownerId() { return owner; }
        @Override public long generation() { return generation; }
        @Override public void stampGeneration(long generation) { this.generation = generation; }
        @Override public boolean retired() { return retired; }
        @Override public void retire() { retired = true; }
        @Override public boolean locationBound() { return locationBound; }
        FakeScreen located() { this.locationBound = true; return this; }
        @Override public Map<Integer, Binding> bindings() { return Map.of(); }
        @Override public Inventory getInventory() { return null; } // pure tests never open
    }

    /** Simulate the manager's deferred open task succeeding for {@code token}. */
    private boolean completeOpen(SessionRegistry registry, UUID playerId, NavToken token) {
        GuiSession session = registry.get(playerId);
        if (session == null || session.pendingGeneration() != token.generation()) return false;
        GuiScreen predecessor = session.current();
        session.setTransitioning(true);
        if (predecessor != null) {
            // F1: predecessor close fires synchronously inside openInventory(next)
            assertEquals(CloseOutcome.IGNORED_TRANSITIONING, registry.applyClose(predecessor));
        }
        session.setTransitioning(false);
        return session.completeOpen(token);
    }

    private GuiSession openRoot(SessionRegistry registry, UUID playerId, GuiScreen screen) {
        GuiSession session = registry.compute(playerId);
        NavToken token = session.beginNavigate(screen, null);
        assertTrue(completeOpen(registry, playerId, token));
        return session;
    }

    /** T1 headline regression (ClubKenoX incident I4/#6): Hub→Live, then Hub's stale close arrives. */
    @Test
    void hubToLiveStaleCloseDoesNotDeregisterLiveSession() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        FakeScreen hub = new FakeScreen("hub", player);
        GuiSession session = openRoot(registry, player, hub);
        assertEquals(hub, session.current());

        FakeScreen live = new FakeScreen("live", player);
        NavToken liveToken = session.beginNavigate(live, null);
        assertTrue(hub.retired(), "predecessor retired at navigate time");
        assertEquals(liveToken.generation(), live.generation(), "screen stamped with navigation generation");

        // Deferred task: openInventory(live) fires hub close synchronously (transitioning window)
        session.setTransitioning(true);
        assertEquals(CloseOutcome.IGNORED_TRANSITIONING, registry.applyClose(hub));
        session.setTransitioning(false);
        assertTrue(session.completeOpen(liveToken));
        assertEquals(live, session.current());

        // The incident: hub's close is (re)delivered after live registered — must be a no-op.
        assertEquals(CloseOutcome.IGNORED_STALE, registry.applyClose(hub));
        assertEquals(1, registry.size(), "live session must survive hub's stale close");
        assertEquals(live, session.current());
        assertTrue(session.isCurrent(liveToken));
        assertTrue(session.isCurrentScreen(live));
        assertFalse(live.retired());
        // Derived roster (T3 live-board seam): live viewers come from the registry alone.
        assertEquals(List.of(player), registry.derivedViewersWhere(s -> s.screenId().equals("live")));
    }

    /** T2/D1: ESC during the deferral window disposes and aborts the pending navigation. */
    @Test
    void escDuringDeferralDisposesAndAbortsPendingNavigation() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        FakeScreen hub = new FakeScreen("hub", player);
        GuiSession session = openRoot(registry, player, hub);
        FakeScreen live = new FakeScreen("live", player);
        NavToken token = session.beginNavigate(live, null);

        // Player presses ESC before the deferred task runs: hub (still current) closes.
        assertEquals(CloseOutcome.DISPOSED, registry.applyClose(hub));
        assertEquals(LifecycleReason.ESC_DURING_DEFER, session.disposeReason());
        assertTrue(registry.isEmpty());
        assertTrue(live.retired(), "pending screen retired on dispose");
        assertFalse(session.completeOpen(token), "pending task must abort after ESC dispose");
    }

    /** T3: double navigation in one tick — first task aborts, second wins. Also owner/freshness guards. */
    @Test
    void doubleNavigateSupersedesAndGuardsMinting() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        FakeScreen hub = new FakeScreen("hub", player);
        GuiSession session = openRoot(registry, player, hub);

        assertThrows(IllegalArgumentException.class,
            () -> session.beginNavigate(new FakeScreen("x", UUID.randomUUID()), null),
            "owner mismatch rejected");
        assertThrows(IllegalArgumentException.class,
            () -> session.beginNavigate(hub, null),
            "reused instance rejected (fresh per navigation)");

        FakeScreen live = new FakeScreen("live", player);
        NavToken first = session.beginNavigate(live, null);
        FakeScreen help = new FakeScreen("help", player);
        NavToken second = session.beginNavigate(help, null);
        assertTrue(live.retired(), "superseded pending screen retired");

        assertFalse(completeOpen(registry, player, first), "superseded task aborts");
        assertTrue(completeOpen(registry, player, second));
        assertEquals(help, session.current());
        assertFalse(session.isCurrent(first));
        assertTrue(session.isCurrent(second));
    }

    /** T4/acceptance: quit purges unconditionally and leaves zero sessions for that player. */
    @Test
    void quitLeavesZeroSessions() {
        SessionRegistry registry = new SessionRegistry();
        List<UUID> evicted = new ArrayList<>();
        registry.setRemovalHook(evicted::add);
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        FakeScreen s1 = new FakeScreen("hub", p1);
        FakeScreen s2 = new FakeScreen("hub", p2);
        GuiSession session1 = openRoot(registry, p1, s1);
        openRoot(registry, p2, s2);
        assertEquals(2, registry.size());

        assertTrue(registry.purge(p1, LifecycleReason.QUIT));
        assertTrue(session1.isDisposed());
        assertEquals(LifecycleReason.QUIT, session1.disposeReason());
        assertTrue(s1.retired(), "quit retire-on-quit (R7)");
        assertEquals(1, registry.size());
        assertEquals(List.of(p1), evicted, "removal hook fired once for cache eviction");
        assertEquals(CloseOutcome.NO_SESSION, registry.applyClose(s1), "late close after quit is a no-op");

        assertTrue(registry.purge(p2, LifecycleReason.QUIT));
        assertTrue(registry.isEmpty(), "zero sessions after all quits");
        assertFalse(registry.purge(p2, LifecycleReason.QUIT), "purge is idempotent");
    }

    /** T5/D2: cancelled open (view == null) disposes fail-closed. */
    @Test
    void cancelledOpenDisposesFailClosed() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        FakeScreen hub = new FakeScreen("hub", player);
        GuiSession session = openRoot(registry, player, hub);
        FakeScreen live = new FakeScreen("live", player);
        NavToken token = session.beginNavigate(live, null);

        session.setTransitioning(true);
        assertEquals(CloseOutcome.IGNORED_TRANSITIONING, registry.applyClose(hub),
            "F1 close still ignored during the cancelled attempt");
        session.setTransitioning(false);
        // Manager branch: view == null → disposeIfCurrent(OPEN_CANCELLED)
        assertTrue(registry.disposeIfCurrent(token, LifecycleReason.OPEN_CANCELLED));
        assertTrue(registry.isEmpty());
        assertEquals(LifecycleReason.OPEN_CANCELLED, session.disposeReason());
        assertTrue(live.retired());
        assertFalse(registry.disposeIfCurrent(token, LifecycleReason.OPEN_CANCELLED), "already disposed");
    }

    /** T6/acceptance: disable leaves zero sessions; every late callback fails currency. */
    @Test
    void disableLeavesZeroSessions() {
        SessionRegistry registry = new SessionRegistry();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();
        GuiSession s1 = openRoot(registry, p1, new FakeScreen("hub", p1));
        GuiSession s2 = openRoot(registry, p2, new FakeScreen("live", p2));
        GuiSession s3 = registry.compute(p3);
        NavToken pending = s3.beginNavigate(new FakeScreen("help", p3), null); // mid-deferral at disable
        assertEquals(3, registry.size());

        assertEquals(3, registry.shutdownAll(LifecycleReason.DISABLE));
        assertTrue(registry.isEmpty(), "zero sessions after disable");
        for (GuiSession s : List.of(s1, s2, s3)) {
            assertTrue(s.isDisposed());
            assertEquals(LifecycleReason.DISABLE, s.disposeReason());
        }
        assertFalse(s3.isCurrent(pending), "late pending callback fails isCurrent after disable");
        assertFalse(s3.completeOpen(pending));
    }

    /** T7/R2: a close queued for screen A (old token) must not close replacement B. */
    @Test
    void staleCloseNowTokenNeverClosesReplacement() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        FakeScreen hub = new FakeScreen("hub", player);
        GuiSession session = openRoot(registry, player, hub);
        NavToken hubToken = session.token().orElseThrow();
        FakeScreen live = new FakeScreen("live", player);
        NavToken liveToken = session.beginNavigate(live, null);
        assertTrue(completeOpen(registry, player, liveToken));

        assertFalse(session.isCurrent(hubToken), "queued closeNow(hubToken) revalidation fails");
        assertTrue(session.isCurrent(liveToken));
        assertEquals(live, session.current());
    }

    /** T8/R4: concurrent loads for the same screen are sequence-guarded, not just screen-guarded. */
    @Test
    void loadSeqDropsStaleCompletions() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        GuiSession session = openRoot(registry, player, new FakeScreen("tickets", player));
        NavToken token = session.token().orElseThrow();
        long seq1 = session.nextLoadSeq();
        long seq2 = session.nextLoadSeq();
        assertFalse(session.isLoadCurrent(token, seq1), "older same-screen load dropped");
        assertTrue(session.isLoadCurrent(token, seq2));

        NavToken next = session.beginNavigate(new FakeScreen("tickets", player), null);
        assertFalse(session.isLoadCurrent(token, seq2), "pre-navigation load dropped after navigate");
        long seq3 = session.nextLoadSeq();
        assertTrue(session.isLoadCurrent(next, seq3));
    }

    /** T9: back factory survives in-place navigation; terminal close clears the stack. */
    @Test
    void backFactoryPreservedThenClearedOnTerminalClose() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        FakeScreen hub = new FakeScreen("hub", player);
        GuiSession session = openRoot(registry, player, hub);

        Supplier<GuiScreen> hubFactory = () -> new FakeScreen("hub", player);
        FakeScreen live = new FakeScreen("live", player);
        NavToken toLive = session.beginNavigate(live, hubFactory);
        assertTrue(completeOpen(registry, player, toLive));
        assertTrue(session.hasBack());

        Supplier<GuiScreen> factory = session.popBack();
        FakeScreen hubAgain = (FakeScreen) factory.get();
        NavToken back = session.beginNavigate(hubAgain, null);
        assertTrue(completeOpen(registry, player, back));
        assertEquals(hubAgain, session.current());
        assertEquals(back.generation(), hubAgain.generation(), "back mints a fresh stamped instance");

        assertEquals(CloseOutcome.DISPOSED, registry.applyClose(hubAgain));
        assertEquals(0, session.backDepth(), "terminal close clears back-stack");
        assertTrue(registry.isEmpty());
    }

    /** T10 + in-flight (R-latch fix): never permanently latched; navigation invalidates in-flight. */
    @Test
    void inFlightClearsAndIsInvalidatedByNavigate() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        GuiSession session = openRoot(registry, player, new FakeScreen("hub", player));
        assertTrue(session.tryBeginInFlight());
        assertFalse(session.tryBeginInFlight(), "second concurrent submission refused");
        session.clearInFlight();
        assertTrue(session.tryBeginInFlight(), "cleared on flush: may begin again (never latched)");

        session.beginNavigate(new FakeScreen("live", player), null);
        assertFalse(session.inFlight(), "navigation invalidates in-flight generation");
        assertTrue(session.tryBeginInFlight(), "fresh generation may begin");
    }

    /** Removal hook fires exactly once per removal across all choke points (evictPlayer seam). */
    @Test
    void removalHookFiresOncePerRemoval() {
        SessionRegistry registry = new SessionRegistry();
        List<UUID> removed = new ArrayList<>();
        registry.setRemovalHook(removed::add);
        UUID player = UUID.randomUUID();
        FakeScreen hub = new FakeScreen("hub", player);
        openRoot(registry, player, hub);
        assertEquals(CloseOutcome.DISPOSED, registry.applyClose(hub));
        assertEquals(CloseOutcome.NO_SESSION, registry.applyClose(hub));
        assertEquals(List.of(player), removed);
    }

    /** T4: quit during the deferral window purges and aborts the pending navigation. */
    @Test
    void quitDuringDeferralDisposesAndAborts() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        FakeScreen hub = new FakeScreen("hub", player);
        GuiSession session = openRoot(registry, player, hub);
        FakeScreen live = new FakeScreen("live", player);
        NavToken pending = session.beginNavigate(live, null);
        assertEquals(live, session.pendingScreen());

        assertTrue(registry.purge(player, LifecycleReason.QUIT));
        assertTrue(registry.isEmpty());
        assertTrue(session.isDisposed());
        assertEquals(LifecycleReason.QUIT, session.disposeReason());
        assertTrue(hub.retired());
        assertTrue(live.retired(), "pending screen retired on quit (R7)");
        assertFalse(session.isCurrent(pending));
        assertFalse(session.completeOpen(pending), "deferred task must abort after quit purge");
    }

    /** D4/R8: teleport fires no close on 26.3 — non-bound sessions survive; location-bound dispose. */
    @Test
    void teleportSurvivesUnlessLocationBound() {
        SessionRegistry registry = new SessionRegistry();
        List<UUID> removed = new ArrayList<>();
        registry.setRemovalHook(removed::add);
        UUID roaming = UUID.randomUUID();
        UUID bound = UUID.randomUUID();
        FakeScreen hub = new FakeScreen("hub", roaming);
        GuiSession roamingSession = openRoot(registry, roaming, hub);
        FakeScreen placed = new FakeScreen("placed", bound).located();
        GuiSession boundSession = openRoot(registry, bound, placed);

        assertFalse(registry.applyTeleport(roaming), "non-bound screen survives teleport");
        assertFalse(roamingSession.isDisposed());
        assertEquals(hub, roamingSession.current());
        assertFalse(hub.retired());

        assertTrue(registry.applyTeleport(bound), "location-bound screen disposes on teleport");
        assertTrue(boundSession.isDisposed());
        assertEquals(LifecycleReason.LOCATION_BOUND, boundSession.disposeReason());
        assertTrue(placed.retired());
        assertEquals(List.of(bound), removed, "only the bound session was removed (hook fired once)");
        assertEquals(1, registry.size());
        assertFalse(registry.applyTeleport(bound), "no session left to teleport-dispose");
    }

    /** T9: derived roster stays truthful across Hub→Live→Hub→Live churn with stale closes interleaved. */
    @Test
    void derivedRosterSurvivesNavigationChurn() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        FakeScreen hub = new FakeScreen("hub", player);
        GuiSession session = openRoot(registry, player, hub);
        assertEquals(List.of(), registry.derivedViewersWhere(s -> s.screenId().equals("live")));
        assertEquals(List.of(player), registry.derivedViewersWhere(s -> s.screenId().equals("hub")));

        FakeScreen live1 = new FakeScreen("live", player);
        assertTrue(completeOpen(registry, player, session.beginNavigate(live1, null)));
        assertEquals(CloseOutcome.IGNORED_STALE, registry.applyClose(hub));
        assertEquals(List.of(player), registry.derivedViewersWhere(s -> s.screenId().equals("live")));

        FakeScreen hub2 = new FakeScreen("hub", player);
        assertTrue(completeOpen(registry, player, session.beginNavigate(hub2, null)));
        assertEquals(CloseOutcome.IGNORED_STALE, registry.applyClose(live1));
        assertEquals(List.of(), registry.derivedViewersWhere(s -> s.screenId().equals("live")));
        assertEquals(List.of(player), registry.derivedViewersWhere(s -> s.screenId().equals("hub")));

        FakeScreen live2 = new FakeScreen("live", player);
        assertTrue(completeOpen(registry, player, session.beginNavigate(live2, null)));
        assertEquals(List.of(player), registry.derivedViewersWhere(s -> s.screenId().equals("live")));
        assertEquals(CloseOutcome.DISPOSED, registry.applyClose(live2));
        assertTrue(registry.isEmpty());
        assertEquals(List.of(), registry.derivedViewersWhere(s -> s.screenId().equals("live")));
    }

    /** T8: back-stack at depth 3 is fully cleared by a terminal close. */
    @Test
    void backStackDepthThreeClearedOnTerminalClose() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        GuiSession session = openRoot(registry, player, new FakeScreen("hub", player));
        for (String id : new String[]{"a", "b", "c"}) {
            NavToken token = session.beginNavigate(new FakeScreen(id, player),
                () -> new FakeScreen("back", player));
            assertTrue(completeOpen(registry, player, token));
        }
        assertEquals(3, session.backDepth());
        GuiScreen top = session.current();
        assertEquals(CloseOutcome.DISPOSED, registry.applyClose(top));
        assertEquals(0, session.backDepth());
        assertTrue(registry.isEmpty());
    }

    /** R5 pure half: ticker cancel handle runs on replace and on dispose (quit). */
    @Test
    void tickerCancelledOnReplaceAndDispose() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        GuiSession session = openRoot(registry, player, new FakeScreen("hub", player));
        List<String> events = new ArrayList<>();
        session.setTickerCancel(() -> events.add("first"));
        session.setTickerCancel(() -> events.add("second"));
        assertEquals(List.of("first"), events, "replaced ticker cancelled immediately");
        assertTrue(registry.purge(player, LifecycleReason.QUIT));
        assertEquals(List.of("first", "second"), events, "dispose cancels the live ticker (quit path)");
    }

    /**
     * M2 harness parity: the test helper above performs NO flushing/painting —
     * it only simulates the manager's open steps. completeOpen itself must make
     * the first paint owed (production SessionManager.invokeInitialPaint then
     * paints and marks it). This pins the obligation at the exact production
     * seam green tests previously hid.
     */
    @Test
    void completeOpenOwesInitialPaintUntilMarked() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        FakeScreen hub = new FakeScreen("hub", player);
        GuiSession session = openRoot(registry, player, hub); // helper never paints
        NavToken token = session.token().orElseThrow();
        assertTrue(session.initialPaintOwed(token), "completeOpen must owe the first paint (M2)");
        assertTrue(session.markInitialPainted(token));
        assertFalse(session.initialPaintOwed(token));
        assertFalse(session.markInitialPainted(token), "second mark refused: nothing owed");
    }

    /** M2 parity continued: paint obligation is generation-scoped and resets on navigate/dispose. */
    @Test
    void initialPaintOwedIsGenerationScoped() {
        SessionRegistry registry = new SessionRegistry();
        UUID player = UUID.randomUUID();
        GuiSession session = openRoot(registry, player, new FakeScreen("hub", player));
        NavToken hubToken = session.token().orElseThrow();
        assertTrue(session.initialPaintOwed(hubToken));
        assertTrue(session.markInitialPainted(hubToken));

        FakeScreen live = new FakeScreen("live", player);
        NavToken liveToken = session.beginNavigate(live, null);
        assertFalse(session.initialPaintOwed(hubToken), "stale token never owed");
        assertFalse(session.initialPaintOwed(liveToken), "pending (not yet opened) owes nothing");
        assertFalse(session.markInitialPainted(liveToken));
        assertTrue(completeOpen(registry, player, liveToken));
        assertTrue(session.initialPaintOwed(liveToken), "owed again after this generation opens");
        assertFalse(session.initialPaintOwed(hubToken));

        assertEquals(CloseOutcome.DISPOSED, registry.applyClose(live));
        assertFalse(session.initialPaintOwed(liveToken), "dispose clears the obligation");
        assertFalse(session.markInitialPainted(liveToken));
    }
}

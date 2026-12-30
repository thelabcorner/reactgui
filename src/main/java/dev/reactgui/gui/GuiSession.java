package dev.reactgui.gui;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Pure per-player GUI session state (contracts/api-v1 §4): generation, current and
 * pending screens, the transitioning window, bounded factory back-stack, ticker
 * cancel handle, load sequence, and click in-flight generation.
 * <p>
 * No Bukkit types and no {@code Player} references — holding only the UUID means a
 * forgotten session can never pin a player/world. All mutation is confined to the
 * owner's entity thread by contract; methods are synchronized defensively so async
 * completions can safely <em>check</em> currency before hopping to that thread.
 * <p>
 * Lifecycle: {@link #beginNavigate} bumps the generation immediately (invalidating
 * every outstanding token) but does <b>not</b> swap {@code current}; the deferred
 * entity task calls {@link #completeOpen(NavToken)} after a successful
 * {@code openInventory}. A close of the still-current predecessor during the
 * deferral is ESC intent and disposes the session (D1); the same close arriving
 * inside the {@code transitioning} window (synchronous F1 close during
 * open-over-open) is ignored.
 */
public final class GuiSession {
    /** Bounded back-stack depth (contracts/api-v1 §4). */
    public static final int MAX_BACK_DEPTH = 12;

    private final UUID playerId;
    private long generation;
    private GuiScreen current;
    private GuiScreen pendingScreen;
    private long pendingGeneration;
    private boolean transitioning;
    private final Deque<Supplier<GuiScreen>> backStack = new ArrayDeque<>();
    private Runnable tickerCancel;
    private long loadSeq;
    private long inFlightGen;
    private boolean flushScheduled; // additive scheduling guard used by SessionManager.scheduleFlush
    private boolean initialPaintOwed; // set by completeOpen; cleared only by markInitialPainted (M2)
    private boolean disposed;
    private LifecycleReason disposeReason;
    private final List<Runnable> disposeHooks = new ArrayList<>();

    public GuiSession(UUID playerId) {
        this.playerId = Objects.requireNonNull(playerId, "playerId");
    }

    public UUID playerId() { return playerId; }

    /** Monotonic generation: bumped on every navigate and on dispose. */
    public synchronized long generation() { return generation; }

    /** The open screen, or null before first open / after dispose. */
    public synchronized GuiScreen current() { return current; }

    /** Screen awaiting the deferred open task, or null outside NAV_SCHEDULED. */
    public synchronized GuiScreen pendingScreen() { return pendingScreen; }

    public synchronized long pendingGeneration() { return pendingGeneration; }

    /** True only inside the synchronous {@code openInventory} window. */
    public synchronized boolean transitioning() { return transitioning; }

    public synchronized void setTransitioning(boolean transitioning) { this.transitioning = transitioning; }

    /** Snapshot copy of the back-stack (newest first). */
    public synchronized Deque<Supplier<GuiScreen>> backStack() { return new ArrayDeque<>(backStack); }

    public synchronized int backDepth() { return backStack.size(); }

    public synchronized boolean hasBack() { return !backStack.isEmpty(); }

    public synchronized long loadSeq() { return loadSeq; }

    /** Generation of the in-flight click submission, 0 when none. Cleared on flush/close — never latched. */
    public synchronized long inFlightGen() { return inFlightGen; }

    public synchronized boolean isDisposed() { return disposed; }

    public synchronized LifecycleReason disposeReason() { return disposeReason; }

    /** Current token, empty before the first navigation. */
    public synchronized Optional<NavToken> token() {
        return generation >= 1 ? Optional.of(new NavToken(playerId, generation)) : Optional.empty();
    }

    /** True iff the token is for this session at its current generation and not disposed. */
    public synchronized boolean isCurrent(NavToken token) {
        return token != null && !disposed && playerId.equals(token.playerId()) && token.generation() == generation;
    }

    /** Click/flush guard: screen is this session's current, unstamped-retired, generation-matching screen. */
    public synchronized boolean isCurrentScreen(GuiScreen screen) {
        return screen != null && !disposed && screen == current && !screen.retired()
            && screen.generation() == generation && playerId.equals(screen.ownerId());
    }

    /**
     * Begin a navigation: bump generation now, retire predecessor and any prior
     * pending screen, optionally push the predecessor's factory, stamp and pend
     * {@code next}. {@code current} is NOT swapped here (ADR A5).
     *
     * @throws IllegalArgumentException if {@code next} belongs to another player or is not freshly minted
     * @throws IllegalStateException if this session is disposed
     */
    public synchronized NavToken beginNavigate(GuiScreen next, Supplier<GuiScreen> backFactory) {
        Objects.requireNonNull(next, "next");
        if (!playerId.equals(next.ownerId()))
            throw new IllegalArgumentException("screen owner " + next.ownerId() + " != session player " + playerId);
        if (disposed) throw new IllegalStateException("session disposed");
        if (next == current || next == pendingScreen)
            throw new IllegalArgumentException("screen instance must be minted fresh per navigation: " + next.screenId());
        if (backFactory != null && current != null) pushBackInternal(backFactory);
        if (current != null) current.retire();
        if (pendingScreen != null) pendingScreen.retire();
        generation++;
        pendingGeneration = generation;
        pendingScreen = next;
        next.stampGeneration(generation);
        transitioning = false;
        inFlightGen = 0;
        initialPaintOwed = false;
        return new NavToken(playerId, generation);
    }

    /**
     * Complete a navigation after {@code openInventory} succeeded: swap pending to
     * current, same generation. Returns false when superseded, disposed, or when
     * the token is not the pending navigation any more.
     */
    public synchronized boolean completeOpen(NavToken token) {
        if (token == null || disposed || pendingScreen == null) return false;
        if (!playerId.equals(token.playerId()) || token.generation() != pendingGeneration) return false;
        current = pendingScreen;
        pendingScreen = null;
        pendingGeneration = 0;
        initialPaintOwed = true; // M2: a successful open OWES a first paint; manager must not leave it blank
        return true;
    }

    /**
     * True while this navigation has opened but its first frame has not been
     * painted yet (QoL M2). Set by {@link #completeOpen}; the production
     * SessionManager paints synchronously after completeOpen via its
     * initial-paint hook. Tests must assert this obligation arises from
     * completeOpen itself — never from harness-side flushing.
     */
    public synchronized boolean initialPaintOwed(NavToken token) {
        return isCurrent(token) && initialPaintOwed && current != null && current.generation() == token.generation();
    }

    /** Clear the owed initial paint after the painter ran for this token. False when not owed/stale. */
    public synchronized boolean markInitialPainted(NavToken token) {
        if (!initialPaintOwed(token)) return false;
        initialPaintOwed = false;
        return true;
    }

    /**
     * Apply a close of {@code closing}. Disposes iff it is the current screen and
     * no transition is in flight (contracts/api-v1 §4). During NAV_SCHEDULED the
     * current screen is still the predecessor, so its close is ESC intent (D1).
     */
    public synchronized CloseOutcome onClose(GuiScreen closing) {
        if (disposed || closing == null) return CloseOutcome.IGNORED_STALE;
        if (transitioning) return CloseOutcome.IGNORED_TRANSITIONING;
        if (closing != current) return CloseOutcome.IGNORED_STALE;
        disposeInternal(pendingScreen != null ? LifecycleReason.ESC_DURING_DEFER : LifecycleReason.TERMINAL_CLOSE);
        return CloseOutcome.DISPOSED;
    }

    /** Dispose iff the token is still current (cancelled-open, retired callbacks). */
    public synchronized boolean disposeIfCurrent(NavToken token, LifecycleReason reason) {
        if (!isCurrent(token)) return false;
        disposeInternal(reason);
        return true;
    }

    /**
     * D4 teleport hook: dispose iff the current screen opted into location-bound
     * semantics. Non-bound screens survive (false) — teleport fires no close on 26.3.
     */
    public synchronized boolean disposeIfLocationBound() {
        if (disposed || current == null || !current.locationBound()) return false;
        disposeInternal(LifecycleReason.LOCATION_BOUND);
        return true;
    }

    /** Idempotent terminal dispose. */
    public synchronized void dispose(LifecycleReason reason) { disposeInternal(reason); }

    private void disposeInternal(LifecycleReason reason) {
        if (disposed) return;
        disposed = true;
        disposeReason = reason != null ? reason : LifecycleReason.TERMINAL_CLOSE;
        generation++;
        if (current != null) current.retire();
        if (pendingScreen != null) pendingScreen.retire();
        current = null;
        pendingScreen = null;
        pendingGeneration = 0;
        transitioning = false;
        inFlightGen = 0;
        flushScheduled = false;
        initialPaintOwed = false;
        backStack.clear();
        Runnable cancel = tickerCancel;
        tickerCancel = null;
        List<Runnable> hooks = new ArrayList<>(disposeHooks);
        disposeHooks.clear();
        runQuietly(cancel);
        for (Runnable hook : hooks) runQuietly(hook);
    }

    private static void runQuietly(Runnable r) {
        if (r == null) return;
        try { r.run(); } catch (RuntimeException ignored) { /* dispose must complete fail-closed */ }
    }

    /** Register a dispose hook (ticker/subscription/cache eviction seam). Runs immediately if already disposed. */
    public synchronized void onDispose(Runnable hook) {
        Objects.requireNonNull(hook, "hook");
        if (disposed) { runQuietly(hook); return; }
        disposeHooks.add(hook);
    }

    /** Install/replace the ticker cancel handle; a replaced ticker is cancelled. */
    public synchronized void setTickerCancel(Runnable cancel) {
        Runnable old = tickerCancel;
        tickerCancel = cancel;
        runQuietly(old);
    }

    public synchronized void pushBack(Supplier<GuiScreen> factory) {
        Objects.requireNonNull(factory, "factory");
        pushBackInternal(factory);
    }

    private void pushBackInternal(Supplier<GuiScreen> factory) {
        if (backStack.size() >= MAX_BACK_DEPTH) backStack.removeLast();
        backStack.push(factory);
    }

    public synchronized Supplier<GuiScreen> popBack() { return backStack.poll(); }

    public synchronized void clearBackStack() { backStack.clear(); }

    /** Next async-load sequence for this session. Capture with the token; stale sequences drop. */
    public synchronized long nextLoadSeq() { return ++loadSeq; }

    public synchronized boolean isLoadCurrent(NavToken token, long seq) {
        return seq != 0 && seq == loadSeq && isCurrent(token);
    }

    /** Begin a click in-flight submission for the current generation. False if already in flight. */
    public synchronized boolean tryBeginInFlight() {
        if (disposed || generation < 1 || inFlightGen == generation) return false;
        inFlightGen = generation;
        return true;
    }

    public synchronized boolean inFlight() { return !disposed && generation >= 1 && inFlightGen == generation; }

    public synchronized void clearInFlight() { inFlightGen = 0; }

    /** Coalescing guard for SessionManager.scheduleFlush: true when this call claimed the pending slot. */
    public synchronized boolean tryMarkFlushScheduled() {
        if (disposed || flushScheduled) return false;
        flushScheduled = true;
        return true;
    }

    public synchronized void clearFlushScheduled() { flushScheduled = false; }

    public synchronized boolean flushScheduled() { return flushScheduled; }
}

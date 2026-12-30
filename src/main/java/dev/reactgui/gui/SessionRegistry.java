package dev.reactgui.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The ONLY viewer registry (contracts/api-v1 §3): {@code Map<UUID,GuiSession>}.
 * Viewer/roster sets are derived by filtering it — never maintained in parallel
 * (the ClubKenoX Hub→Live freeze, incident I4). Keyed by UUID only; no
 * {@code Player} references are ever stored.
 * <p>
 * Every removal choke point (close-dispose, purge, dispose-if-current,
 * shutdown) fires the removal hook exactly once — the seam reconciler cache
 * eviction ({@code ViewPatchCache.evictPlayer}) attaches to, since generation
 * bumps alone would orphan cache entries.
 */
public final class SessionRegistry {
    private final ConcurrentHashMap<UUID, GuiSession> sessions = new ConcurrentHashMap<>();
    private volatile Consumer<UUID> removalHook;

    public Optional<GuiSession> find(UUID playerId) {
        return Optional.ofNullable(sessions.get(Objects.requireNonNull(playerId, "playerId")));
    }

    /** Nullable lookup for hot paths; prefer {@link #find(UUID)} at call sites that branch. */
    public GuiSession get(UUID playerId) { return sessions.get(playerId); }

    public GuiSession compute(UUID playerId) {
        return sessions.computeIfAbsent(Objects.requireNonNull(playerId, "playerId"), GuiSession::new);
    }

    /** CAS remove: only the exact session instance is removed. Fires the removal hook on success. */
    public boolean remove(UUID playerId, GuiSession session) {
        boolean removed = sessions.remove(playerId, session);
        if (removed) fireRemoval(playerId);
        return removed;
    }

    /** Install the per-removal hook (cache eviction seam). Null clears it. */
    public void setRemovalHook(Consumer<UUID> hook) { this.removalHook = hook; }

    private void fireRemoval(UUID playerId) {
        Consumer<UUID> hook = removalHook;
        if (hook == null) return;
        try { hook.accept(playerId); } catch (RuntimeException ignored) { /* removal already durable */ }
    }

    public int size() { return sessions.size(); }

    public boolean isEmpty() { return sessions.isEmpty(); }

    public List<GuiSession> snapshot() { return List.copyOf(sessions.values()); }

    /**
     * Apply a screen close: dispose+remove iff the registry says DISPOSED.
     * A superseded screen's close is a no-op here — the stale-close regression guard.
     */
    public CloseOutcome applyClose(GuiScreen closing) {
        if (closing == null) return CloseOutcome.NO_SESSION;
        GuiSession session = sessions.get(closing.ownerId());
        if (session == null) return CloseOutcome.NO_SESSION;
        CloseOutcome outcome = session.onClose(closing);
        if (outcome == CloseOutcome.DISPOSED && sessions.remove(closing.ownerId(), session))
            fireRemoval(closing.ownerId());
        return outcome;
    }

    /** Unconditional purge (quit): remove first so late callbacks find nothing, then dispose. */
    public boolean purge(UUID playerId, LifecycleReason reason) {
        GuiSession session = sessions.remove(playerId);
        if (session == null) return false;
        session.dispose(reason);
        fireRemoval(playerId);
        return true;
    }

    /** Dispose+remove iff the token is still that session's current generation. */
    public boolean disposeIfCurrent(NavToken token, LifecycleReason reason) {
        if (token == null) return false;
        GuiSession session = sessions.get(token.playerId());
        if (session == null) return false;
        boolean disposed = session.disposeIfCurrent(token, reason);
        if (disposed && sessions.remove(token.playerId(), session)) fireRemoval(token.playerId());
        return disposed;
    }

    /**
     * D4 teleport choke point: dispose+remove iff the current screen is
     * location-bound. Non-bound sessions survive untouched (no close event fires).
     */
    public boolean applyTeleport(UUID playerId) {
        if (playerId == null) return false;
        GuiSession session = sessions.get(playerId);
        if (session == null) return false;
        boolean disposed = session.disposeIfLocationBound();
        if (disposed && sessions.remove(playerId, session)) fireRemoval(playerId);
        return disposed;
    }

    /** Dispose every session (disable). Returns how many were removed. */
    public int shutdownAll(LifecycleReason reason) {
        int removed = 0;
        for (GuiSession session : snapshot()) {
            session.dispose(reason);
            if (sessions.remove(session.playerId(), session)) {
                removed++;
                fireRemoval(session.playerId());
            }
        }
        return removed;
    }

    /** Derived viewer roster: UUIDs whose live current screen matches. Never a maintained set. */
    public List<UUID> derivedViewersWhere(Predicate<? super GuiScreen> screenType) {
        Objects.requireNonNull(screenType, "screenType");
        List<UUID> out = new ArrayList<>();
        for (GuiSession session : snapshot()) {
            GuiScreen current = session.current();
            if (!session.isDisposed() && current != null && screenType.test(current)) out.add(session.playerId());
        }
        return List.copyOf(out);
    }
}

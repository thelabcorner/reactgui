package dev.reactgui;

import org.bukkit.event.inventory.ClickType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Headless stand-in for the §4 session/navigation + §2 flush runtime, used ONLY by
 * example tests. Encodes the frozen semantics the examples rely on:
 * generation bumped at navigate-call, swap-current in the deferred task,
 * transitioning only around open, stale close (holder != current) is a no-op,
 * ESC during deferral aborts, flush = render + changed-slot diff, no reopen.
 * The real runtime (sessions/reconciler lanes) replaces this class.
 */
final class FakeGuiRuntime {

    record Factory(String id, Supplier<RenderPlan> render) {}

    static final class Session {
        final UUID playerId;
        Factory current;
        Factory pending;
        long generation;
        boolean transitioning;
        boolean disposed;
        final Deque<Factory> backStack = new ArrayDeque<>();
        RenderPlan applied;
        List<SlotSpec> shown = new ArrayList<>();
        int flushCount;
        int totalChangedSlots;
        final SubmitGuard guard = new SubmitGuard();
        final List<String> denials = new ArrayList<>();
        final List<RuntimeException> handlerErrors = new ArrayList<>();
        Factory staleCloseDuringOpen;

        Session(UUID playerId) { this.playerId = playerId; }
    }

    // The ONLY viewer registry (contract S3). All viewer sets derive from this map.
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Deque<Runnable> deferred = new ArrayDeque<>();

    Session open(UUID player, Factory factory) {
        Session s = sessions.computeIfAbsent(player, Session::new);
        s.generation++;
        s.transitioning = true;
        s.current = factory;
        flush(s);
        s.transitioning = false;
        return s;
    }

    Session session(UUID player) { return sessions.get(player); }
    boolean hasSession(UUID player) { return sessions.containsKey(player); }

    /** Viewer ids whose CURRENT screen is {@code screenId} — derived, never tracked. */
    List<UUID> viewersOn(String screenId) {
        List<UUID> out = new ArrayList<>();
        sessions.forEach((id, s) -> {
            if (!s.disposed && s.current != null && s.current.id().equals(screenId)) out.add(id);
        });
        return out;
    }

    void navigate(UUID player, Factory target, boolean pushPrev) {
        Session s = sessions.get(player);
        if (s == null || s.disposed) return;
        s.generation++;              // bump NOW: invalidates everything outstanding
        s.pending = target;
        deferred.add(() -> {
            Session cur = sessions.get(player);          // re-fetch, never capture
            if (cur == null || cur.disposed) return;     // ESC'd / quit meanwhile: abort
            if (cur.pending != target) return;           // superseded
            if (pushPrev && cur.current != null) cur.backStack.push(cur.current);
            Factory predecessor = cur.current;
            cur.transitioning = true;
            cur.current = target;
            cur.pending = null;
            flush(cur);
            cur.transitioning = false;
            // Real Bukkit: opening B fires A's close synchronously mid-open (F1).
            // The stale close is delivered here, while transitioning / just after;
            // it must be a no-op for the successor (incident I4).
            if (predecessor != null) onClose(player, predecessor);
        });
    }

    void runDeferred() {
        while (!deferred.isEmpty()) deferred.pollFirst().run();
    }

    /** Close event for one specific screen instance (stale or genuine). */
    void onClose(UUID player, Factory holder) {
        Session s = sessions.get(player);
        if (s == null || s.transitioning) return;        // F1 during open-over-open
        if (s.current != holder) return;                 // stale: superseded screen
        dispose(player, s);
    }

    private void dispose(UUID player, Session s) {
        s.disposed = true;
        s.generation++;
        s.pending = null;
        s.backStack.clear();
        sessions.remove(player, s);
    }

    /** Render current factory and apply changed slots only. Returns changed count. */
    int flush(Session s) {
        if (s.disposed || s.current == null) return 0;
        RenderPlan plan = s.current.render().get();
        if (s.shown.size() != plan.size()) s.shown = new ArrayList<>(Collections.nCopies(plan.size(), null));
        int changed = 0;
        for (int i = 0; i < plan.size(); i++) {
            if (!Objects.equals(plan.at(i), s.shown.get(i))) {
                s.shown.set(i, plan.at(i));
                changed++;
            }
        }
        s.applied = plan;
        s.flushCount++;
        s.totalChangedSlots += changed;
        return changed;
    }

    void flushAll() {
        for (Session s : List.copyOf(sessions.values())) flush(s);
    }

    /** Dispatch a click through the applied plan's bindings. Contained like S6. */
    boolean click(UUID player, int slot, ClickType type) {
        Session s = sessions.get(player);
        if (s == null || s.applied == null) return false;
        Binding binding = s.applied.bindings().get(slot);
        if (binding == null || !binding.accepts(type)) return false;
        Factory atClick = s.current;
        ClickCtx ctx = new ClickCtx() {
            @Override public UUID viewerId() { return player; }
            @Override public int slot() { return slot; }
            @Override public ClickType click() { return type; }
            @Override public boolean shift() { return type == ClickType.SHIFT_LEFT || type == ClickType.SHIFT_RIGHT; }
            @Override public void navigate(String screenId, Supplier<RenderPlan> next) {
                FakeGuiRuntime.this.navigate(player, new Factory(screenId, next), true);
            }
            @Override public void back() {
                if (!s.backStack.isEmpty()) {
                    Factory prev = s.backStack.pop();
                    FakeGuiRuntime.this.navigate(player, prev, false);
                }
            }
            @Override public void close() {
                // Token-checked deferred close: only if this screen is still current.
                deferred.add(() -> {
                    if (sessions.get(player) == s && s.current == atClick) onClose(player, atClick);
                });
            }
            @Override public void deny(String miniMessageReason) {
                s.denials.add(Texts.plain(Texts.mm(miniMessageReason)));
            }
            @Override public boolean submit(String idempotencyKey, Runnable action) {
                return s.guard.trySubmit(player, idempotencyKey, action);
            }
        };
        try {
            binding.handler().accept(ctx);
            return true;
        } catch (RuntimeException ex) {
            s.handlerErrors.add(ex);   // contained: screen stays open and consistent
            return true;
        }
    }
}

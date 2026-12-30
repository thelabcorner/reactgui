package dev.reactgui.gui;

import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Burst-coalescing flush state (contracts/api-v1 §1/§2/§8). This class owns
 * ONLY coalescing state (dirty flag + latest render supplier per view,
 * O(1) memory): it never schedules tasks. Scheduling the flush on the
 * owner entity thread belongs to sessions (which binds store subscriptions
 * to {@code scheduleFlush}); the store's flushNow owns the off-owner-thread
 * guard for store-driven renders. Keeping one scheduling layer avoids
 * double-render.
 *
 * <p>Level-triggered: rendering happens at flush time from the latest
 * supplier and is diffed against the last committed baseline, so
 * A-&gt;B-&gt;A between flushes renders zero patches (ADR A16). Flush must
 * run on the owner entity thread; the {@code revalidator} (supplied by
 * sessions: online + generation current + open holder is this screen)
 * gates every commit.
 *
 * <p>Dirty-mark consumption (hardening): a mark is consumed ONLY by a
 * terminal outcome for that exact mark instance — APPLIED, or FAILED
 * (poison supplier; sessions fail-closes and evicts the session). A
 * stale drop (revalidator false) RETAINS the mark: upstream invalidation
 * is level-triggered, so consuming here would silently lose the update
 * (no new publish means no new dirty notification). A newer mark that
 * lands mid-flush is a distinct instance and is never eaten by the
 * in-flight flush's conditional consume.
 */
public final class TickBatcher {

    private final ViewPatchCache cache;
    private final ItemFactory factory;
    /** One markDirty call = one Mark instance, so conditional consume is per-mark even if callers reuse a supplier object. */
    private record Mark(Supplier<RenderPlan> supplier) {
    }

    private final ConcurrentHashMap<ViewKey, Mark> pending = new ConcurrentHashMap<>();

    public TickBatcher() {
        this(new ViewPatchCache(), new ItemFactory());
    }

    public TickBatcher(ViewPatchCache cache, ItemFactory factory) {
        this.cache = Objects.requireNonNull(cache, "cache");
        this.factory = Objects.requireNonNull(factory, "factory");
    }

    public ViewPatchCache cache() {
        return cache;
    }

    public ItemFactory factory() {
        return factory;
    }

    /**
     * Marks a view dirty with its latest render supplier. Bursts coalesce:
     * repeated marks replace the supplier pointer; only the latest renders,
     * once, at flush. Safe to call from any thread (store onDirty consumer).
     */
    public void markDirty(ViewKey key, Supplier<RenderPlan> renderSupplier) {
        pending.put(Objects.requireNonNull(key, "key"),
                new Mark(Objects.requireNonNull(renderSupplier, "renderSupplier")));
    }

    public boolean isDirty(ViewKey key) {
        return pending.containsKey(Objects.requireNonNull(key, "key"));
    }

    public int pendingCount() {
        return pending.size();
    }

    /** Drops pending marks for one player (terminal dispose hook). */
    public void evictPlayer(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        pending.keySet().removeIf(key -> key.playerId().equals(playerId));
        cache.evictPlayer(playerId);
    }

    /**
     * Renders the latest plan for {@code key}, revalidates, diffs against
     * the committed baseline, and writes changed slots only through
     * {@code writer}. Must be called on the owner entity thread.
     * {@code revalidator} may be null (= always current); sessions supplies
     * its generation/holder check in production.
     */
    public FlushResult flush(ViewKey key, SlotWriter writer, BooleanSupplier revalidator) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(writer, "writer");
        Mark mark = pending.get(key);
        if (mark == null) {
            return FlushResult.noop(key);
        }
        if (revalidator != null && !revalidator.getAsBoolean()) {
            // STALE: retain the dirty mark (see class javadoc). Consuming it
            // here would lose the update — level-triggered upstream will not
            // re-notify without a new publish.
            return FlushResult.droppedStale(key);
        }
        Patch patch = null;
        try {
            RenderPlan plan = Objects.requireNonNull(mark.supplier().get(), "render supplier returned null");
            var baseline = cache.committed(key);
            List<SlotSpec> prevSlots = baseline.map(ViewPatchCache.Committed::slots)
                    .orElseGet(() -> Collections.nCopies(plan.slots().size(), null));
            Map<Integer, dev.reactgui.Binding> prevActions = baseline
                    .map(ViewPatchCache.Committed::bindings)
                    .orElseGet(Map::of);
            patch = Reconciler.diff(prevSlots, plan.slots(), prevActions, plan.bindings());
            for (SlotPatch change : patch.slotChanges()) {
                writer.setItem(change.slot(),
                        change.spec() == null ? null : factory.render(change.spec()));
            }
            cache.commit(key, plan);
            pending.remove(key, mark); // consume ONLY this mark; a newer mark survives
            return FlushResult.applied(key, patch);
        } catch (RuntimeException e) {
            // Fail-closed per contract §6: sessions closes THIS session;
            // other sessions are unaffected. Baseline stays uncommitted.
            // The poison mark is consumed so a throwing supplier cannot retry-loop.
            pending.remove(key, mark);
            return FlushResult.failed(key, e, patch);
        }
    }

    /**
     * Immediate flush on the caller's (owner entity) thread — the
     * paint-before-successor-open lane. Same code path as {@link #flush};
     * sessions owns the enumerated call sites and the thread precondition.
     */
    public FlushResult flushSync(ViewKey key, SlotWriter writer, BooleanSupplier revalidator) {
        return flush(key, writer, revalidator);
    }

    /** Flushes every currently-dirty view once. Providers resolve per-key writer/revalidator. */
    public List<FlushResult> flushAll(Function<ViewKey, SlotWriter> writers,
                                      Function<ViewKey, BooleanSupplier> revalidators) {
        Objects.requireNonNull(writers, "writers");
        List<FlushResult> results = new ArrayList<>();
        for (ViewKey key : new ArrayList<>(pending.keySet())) {
            SlotWriter writer = writers.apply(key);
            if (writer == null) continue;
            BooleanSupplier revalidator = revalidators == null ? null : revalidators.apply(key);
            results.add(flush(key, writer, revalidator));
        }
        return results;
    }
}

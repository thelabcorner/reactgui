package dev.reactgui.gui;

import dev.reactgui.Binding;
import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-viewer last-committed plan cache (contracts/api-v1 §2/§3): the
 * baseline every diff compares against. Keyed by {@link ViewKey}; a missing
 * entry means "nothing committed yet" and the reconciler treats the
 * baseline as all-empty slots of the new plan's size.
 *
 * <p>Sessions evict on terminal dispose/quit/disable via
 * {@link #evictPlayer(UUID)} (all generations) — generation bumps alone
 * would orphan entries. {@link #adopt} re-baselines from externally
 * observed specs after a recovery resync.
 */
public final class ViewPatchCache {

    /** One committed baseline: specs (null = empty slot) + action tokens. */
    public record Committed(List<SlotSpec> slots, Map<Integer, Binding> bindings) {
        public Committed {
            Objects.requireNonNull(slots, "slots");
            slots = Collections.unmodifiableList(new ArrayList<>(slots));
            bindings = bindings == null ? Map.of() : Map.copyOf(bindings);
        }
    }

    private final ConcurrentHashMap<ViewKey, Committed> committedByView = new ConcurrentHashMap<>();

    public Optional<Committed> committed(ViewKey key) {
        return Optional.ofNullable(committedByView.get(Objects.requireNonNull(key, "key")));
    }

    public void commit(ViewKey key, RenderPlan plan) {
        Objects.requireNonNull(plan, "plan");
        committedByView.put(Objects.requireNonNull(key, "key"),
                new Committed(plan.slots(), plan.bindings()));
    }

    /** Re-baseline from observed specs (recovery path; see contract §2). */
    public void adopt(ViewKey key, List<SlotSpec> baselineSlots, Map<Integer, Binding> baselineBindings) {
        committedByView.put(Objects.requireNonNull(key, "key"),
                new Committed(baselineSlots, baselineBindings));
    }

    public void evict(ViewKey key) {
        committedByView.remove(Objects.requireNonNull(key, "key"));
    }

    /** Evicts every generation for one player (terminal dispose hook). */
    public void evictPlayer(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId");
        committedByView.keySet().removeIf(key -> key.playerId().equals(playerId));
    }

    public int size() {
        return committedByView.size();
    }
}

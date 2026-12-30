package dev.reactgui.gui;

import dev.reactgui.Binding;
import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Pure keyed diff (contracts/api-v1 §2, ADR A9/A10). No inventory access, no
 * scheduling, no mutation of inputs — unit-testable without a server.
 * Operates on the canonical {@code dev.reactgui} types (items/dx lanes own
 * {@code SlotSpec}/{@code RenderPlan}/{@code Binding}).
 *
 * <p>Slots are fixed positions, so identity at a position is the full
 * {@link SlotSpec} value (which embeds the stable logical key): equal spec
 * at a slot bails out with zero patches; any difference — including an
 * amount-only change or a key change with identical material — patches.
 * Actions are diffed in the same pass so a moved/rebound handler never
 * goes stale after a visual bailout.
 */
public final class Reconciler {

    private Reconciler() {
    }

    /**
     * @throws IllegalArgumentException if slot counts differ (fail-closed:
     *         a row-count change mid-generation is a programming error, and
     *         the caller must abort the flush rather than partially apply)
     */
    public static Patch diff(List<SlotSpec> prevSlots, List<SlotSpec> nextSlots,
                             Map<Integer, Binding> prevActions, Map<Integer, Binding> nextActions) {
        Objects.requireNonNull(prevSlots, "prevSlots");
        Objects.requireNonNull(nextSlots, "nextSlots");
        if (prevSlots.size() != nextSlots.size()) {
            throw new IllegalArgumentException(
                    "slot count mismatch: " + prevSlots.size() + " vs " + nextSlots.size()
                            + " (row count is a screen-generation property)");
        }
        Map<Integer, Binding> prev = prevActions == null ? Map.of() : prevActions;
        Map<Integer, Binding> next = nextActions == null ? Map.of() : nextActions;

        List<SlotPatch> changes = new ArrayList<>();
        int skipped = 0;
        for (int slot = 0; slot < nextSlots.size(); slot++) {
            SlotSpec nextSpec = nextSlots.get(slot);
            if (Objects.equals(prevSlots.get(slot), nextSpec)) {
                skipped++;
            } else {
                changes.add(new SlotPatch(slot, nextSpec));
            }
        }

        Map<Integer, Binding> actionChanges = new HashMap<>();
        Set<Integer> allSlots = new TreeSet<>(prev.keySet());
        allSlots.addAll(next.keySet());
        for (int slot : allSlots) {
            Binding before = prev.get(slot);
            Binding after = next.get(slot);
            if (!Objects.equals(before, after)) {
                actionChanges.put(slot, after); // null value = binding removed
            }
        }

        return new Patch(changes, actionChanges, nextSlots.size(), skipped, changes.size());
    }

    /** Convenience overload diffing two whole plans. */
    public static Patch diff(RenderPlan prev, RenderPlan next) {
        Objects.requireNonNull(prev, "prev");
        Objects.requireNonNull(next, "next");
        return diff(prev.slots(), next.slots(), prev.bindings(), next.bindings());
    }
}

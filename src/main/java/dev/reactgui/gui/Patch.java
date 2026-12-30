package dev.reactgui.gui;

import dev.reactgui.Binding;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Result of diffing two committed/rendered plans (contracts/api-v1 §2).
 * {@code compared == skipped + patched} always. {@code actionChanges} maps a
 * slot to its new {@link Binding} ({@code null} value = binding removed); an
 * actions-only patch has zero {@code slotChanges} but is still a real commit.
 *
 * <p>Action comparison is strict record equality, which includes the
 * handler reference: screens should keep stable handler references for
 * clean bailout metrics. A fresh lambda per render reports action churn
 * but still produces zero visual writes — correctness is unaffected.
 */
public record Patch(
        List<SlotPatch> slotChanges,
        Map<Integer, Binding> actionChanges,
        int compared,
        int skipped,
        int patched) {

    public Patch {
        slotChanges = List.copyOf(Objects.requireNonNull(slotChanges, "slotChanges"));
        // HashMap copy tolerates null values (binding removal markers).
        actionChanges = Collections.unmodifiableMap(
                new HashMap<>(Objects.requireNonNull(actionChanges, "actionChanges")));
        if (compared < 0 || skipped < 0 || patched < 0) {
            throw new IllegalArgumentException("metrics must be non-negative");
        }
        if (patched != slotChanges.size()) {
            throw new IllegalArgumentException("patched must equal slotChanges.size()");
        }
        if (compared != skipped + patched) {
            throw new IllegalArgumentException("compared must equal skipped + patched");
        }
    }

    public static Patch empty(int compared) {
        return new Patch(List.of(), Map.of(), compared, compared, 0);
    }

    public boolean isVisualEmpty() {
        return slotChanges.isEmpty();
    }

    public boolean isEmpty() {
        return slotChanges.isEmpty() && actionChanges.isEmpty();
    }

    /** Bailout rate in [0,1]; 1.0 when nothing was written. */
    public double bailoutRate() {
        return compared == 0 ? 1.0 : (double) skipped / (double) compared;
    }
}

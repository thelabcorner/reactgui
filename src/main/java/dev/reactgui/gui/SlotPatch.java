package dev.reactgui.gui;

import dev.reactgui.SlotSpec;

/**
 * One changed slot in a commit: {@code spec == null} clears the slot.
 * Produced only by {@link Reconciler#diff}; applied via {@link SlotWriter}.
 * Uses the canonical {@code dev.reactgui.SlotSpec} (items lane, §5).
 */
public record SlotPatch(int slot, SlotSpec spec) {
}

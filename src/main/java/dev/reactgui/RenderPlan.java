package dev.reactgui;

import dev.reactgui.dx.Placed;
import net.kyori.adventure.text.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Output of a pure screen render (contracts/api-v1 S2): rows*9 slots (null = empty)
 * plus the slot->binding map, diffed together in one commit. Rendering touches NO
 * Inventory; the runtime applies changed slots on the entity thread.
 */
public record RenderPlan(
        int rows,
        Component title,
        List<SlotSpec> slots,
        Map<Integer, Binding> bindings) {

    public RenderPlan {
        if (rows < 1 || rows > 6) throw new IllegalArgumentException("rows 1..6, got " + rows);
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(slots, "slots");
        if (slots.size() != rows * 9) {
            throw new IllegalArgumentException("slots size " + slots.size() + " != rows*9 " + (rows * 9));
        }
        slots = Collections.unmodifiableList(new ArrayList<>(slots));
        bindings = bindings == null ? Map.of() : Map.copyOf(bindings);
    }

    public SlotSpec at(int slot) { return slots.get(slot); }
    public int size() { return rows * 9; }

    public static Builder builder(int rows, Component title) {
        return new Builder(rows, title);
    }

    /** Fluent plan assembly. Placing twice on a slot overwrites the spec (last wins). */
    public static final class Builder {
        private final int rows;
        private final Component title;
        private final SlotSpec[] slots;
        private final Map<Integer, Binding> bindings = new HashMap<>();

        private Builder(int rows, Component title) {
            if (rows < 1 || rows > 6) throw new IllegalArgumentException("rows 1..6, got " + rows);
            this.rows = rows;
            this.title = Objects.requireNonNull(title, "title");
            this.slots = new SlotSpec[rows * 9];
        }

        public Builder place(int slot, SlotSpec spec) {
            return place(slot, spec, null);
        }

        public Builder place(int slot, SlotSpec spec, Binding binding) {
            check(slot);
            slots[slot] = spec;
            if (binding != null) bindings.put(slot, binding);
            else bindings.remove(slot);
            return this;
        }

        public Builder place(int slot, Placed placed) {
            return place(slot, placed.spec(), placed.binding());
        }

        public Builder fill(int[] targetSlots, SlotSpec spec) {
            for (int s : targetSlots) place(s, spec);
            return this;
        }

        public Builder bind(int slot, Binding binding) {
            check(slot);
            bindings.put(slot, binding);
            return this;
        }

        private void check(int slot) {
            if (slot < 0 || slot >= slots.length) {
                throw new IllegalArgumentException("slot " + slot + " out of range 0.." + (slots.length - 1));
            }
        }

        public RenderPlan build() {
            List<SlotSpec> list = new ArrayList<>(slots.length);
            Collections.addAll(list, slots);
            return new RenderPlan(rows, title, list, bindings);
        }
    }
}

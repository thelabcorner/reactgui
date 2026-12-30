package dev.reactgui.dx;

import dev.reactgui.Binding;
import dev.reactgui.SlotSpec;

/** A spec + its binding as one placeable unit (chrome helpers return these). */
public record Placed(SlotSpec spec, Binding binding) {
    public static Placed of(SlotSpec spec, Binding binding) {
        return new Placed(spec, binding);
    }

    public static Placed specOnly(SlotSpec spec) {
        return new Placed(spec, null);
    }
}

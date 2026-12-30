package dev.reactgui.example;

import java.util.Set;
import java.util.UUID;

/** Immutable ticket snapshot (T1 props). Ownership is checked by the runtime/session. */
public record TicketState(
        long id,
        UUID owner,
        Set<Integer> spots,
        long betMinor,
        boolean multiplier) {

    public TicketState {
        spots = Set.copyOf(spots);
    }

    public int caughtIn(DrawState draw) {
        return KenoMath.caught(spots, draw.numbers());
    }

    public long payoutFor(DrawState draw) {
        return KenoMath.payoutMinor(betMinor, spots.size(), caughtIn(draw), multiplier, draw.wheel());
    }
}

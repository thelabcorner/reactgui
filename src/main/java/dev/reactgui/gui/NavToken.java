package dev.reactgui.gui;

import java.util.Objects;
import java.util.UUID;

/**
 * Generation token for one navigation of one player's session (contracts/api-v1 §4).
 * Every deferred task, async load, and purchase callback captures the token that was
 * current when it was scheduled; {@link GuiSession#isCurrent(NavToken)} decides
 * whether it may still mutate or navigate. Tokens are minted only by
 * {@link GuiSession#beginNavigate(GuiScreen, java.util.function.Supplier)}.
 */
public record NavToken(UUID playerId, long generation) {
    public NavToken {
        Objects.requireNonNull(playerId, "playerId");
        if (generation < 1) throw new IllegalArgumentException("generation must be >= 1: " + generation);
    }
}

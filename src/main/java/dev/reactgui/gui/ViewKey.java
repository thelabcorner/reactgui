package dev.reactgui.gui;

import java.util.Objects;
import java.util.UUID;

/**
 * Identity of one viewer's committed view (contracts/api-v1 §2/§3/§4):
 * player + session generation + screen id. Generation is part of the key
 * because title and row count are screen-generation properties — a
 * navigation always mints a fresh key, so stale flushes can never diff
 * against a successor's baseline.
 */
public record ViewKey(UUID playerId, long generation, String screenId) {

    public ViewKey {
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(screenId, "screenId");
        if (screenId.isBlank()) throw new IllegalArgumentException("screenId must not be blank");
        if (generation < 0) throw new IllegalArgumentException("generation must be >= 0");
    }
}

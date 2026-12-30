package dev.reactgui.store;

/**
 * Pure slice selector over an immutable store snapshot (contracts/api-v1 §1).
 * Implementations must be pure functions: no Bukkit API, no mutation, no
 * captured mutable state. They are evaluated off-thread at publish-marking
 * time and again on the owner (entity) thread at flush time.
 */
@FunctionalInterface
public interface Selector<S, T> {
    T select(S snapshot);
}

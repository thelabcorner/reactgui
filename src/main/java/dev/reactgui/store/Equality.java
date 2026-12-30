package dev.reactgui.store;

import java.util.Objects;

/**
 * Slice equality used by the level-triggered gate (contracts/api-v1 §1):
 * a flush delivers only when {@code !equal(lastDelivered, latest)}.
 * Default is value equality ({@link Objects#equals}) — the Java analogue of
 * React's referential-stability requirement for {@code Object.is}: snapshots
 * and slices are immutable records replaced wholesale, so equal slices are
 * interchangeable. Use a custom equality for derived slices (e.g. select a
 * derived tier instead of the raw value that changes every activity tick —
 * the PermissionSync precedent).
 */
@FunctionalInterface
public interface Equality<T> {
    boolean equal(T a, T b);

    static <T> Equality<T> valueEquality() {
        return (a, b) -> Objects.equals(a, b);
    }
}

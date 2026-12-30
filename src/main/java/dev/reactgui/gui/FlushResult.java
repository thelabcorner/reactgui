package dev.reactgui.gui;

import java.util.Objects;

/**
 * Outcome of one {@link TickBatcher} flush (contracts/api-v1 §2/§6):
 * <ul>
 *   <li>{@code APPLIED} — patch written (possibly zero slots) and baseline
 *       committed. Sessions clear {@code inFlightGen} on this.</li>
 *   <li>{@code DROPPED_STALE} — revalidator rejected (superseded generation,
 *       offline, or no longer the open screen); nothing written, cache
 *       untouched, and the pending dirty mark is RETAINED for a later flush
 *       (hardening: consuming it would lose an update that level-triggered
 *       upstream will never re-notify).</li>
 *   <li>{@code FAILED} — render/diff/apply threw; flush aborted fail-closed
 *       (sessions closes that session), cache NOT committed, so a later
 *       flush re-diffs from the old baseline (re-apply is idempotent).</li>
 *   <li>{@code NOOP} — nothing was dirty for the key.</li>
 * </ul>
 * {@code patch} is null for NOOP and for FAILED-before-diff.
 */
public record FlushResult(ViewKey key, Status status, Patch patch, RuntimeException error) {

    public enum Status {
        APPLIED, DROPPED_STALE, FAILED, NOOP
    }

    public FlushResult {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(status, "status");
    }

    public static FlushResult applied(ViewKey key, Patch patch) {
        return new FlushResult(key, Status.APPLIED, Objects.requireNonNull(patch, "patch"), null);
    }

    public static FlushResult droppedStale(ViewKey key) {
        return new FlushResult(key, Status.DROPPED_STALE, null, null);
    }

    public static FlushResult failed(ViewKey key, RuntimeException error, Patch patchOrNull) {
        return new FlushResult(key, Status.FAILED, patchOrNull, Objects.requireNonNull(error, "error"));
    }

    public static FlushResult noop(ViewKey key) {
        return new FlushResult(key, Status.NOOP, null, null);
    }

    public boolean applied() {
        return status == Status.APPLIED;
    }

    /** Slots actually written; 0 unless APPLIED with a patch. */
    public int patchedSlots() {
        return patch == null ? 0 : patch.patched();
    }
}

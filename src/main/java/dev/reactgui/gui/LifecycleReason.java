package dev.reactgui.gui;

/**
 * Why a session transitioned. Navigation reasons are telemetry for logs;
 * dispose reasons are recorded on the session ({@link GuiSession#disposeReason()}).
 * The Bukkit {@code InventoryCloseEvent.Reason} is never used for correctness
 * (contracts/api-v1 §4, ADR A1/A5) — it is logged alongside these reasons only.
 */
public enum LifecycleReason {
    /** Root or forward navigation begun (log telemetry). */
    NAVIGATE,
    /** Back navigation begun (log telemetry). */
    BACK,
    /** The current screen was closed while no navigation was pending. */
    TERMINAL_CLOSE,
    /** The current screen was closed while a navigation was deferred (ESC intent, D1). */
    ESC_DURING_DEFER,
    /** {@code openInventory} returned null (open event cancelled): fail-closed dispose (D2). */
    OPEN_CANCELLED,
    /** Owner entity scheduler retired before a queued task could run. */
    ENTITY_RETIRED,
    /** Scheduling on the entity scheduler threw (e.g. plugin disabled). */
    SCHEDULE_FAILED,
    /** Teleport of a location-bound screen (opt-in D4 hook); non-bound screens survive teleport. */
    LOCATION_BOUND,
    /** Player quit: unconditional purge. */
    QUIT,
    /** Plugin disable: all generations bumped, holder screens closed, registry cleared. */
    DISABLE
}

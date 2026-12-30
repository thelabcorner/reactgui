package dev.reactgui.gui;

/** Outcome of applying an {@code InventoryCloseEvent} to the session registry. */
public enum CloseOutcome {
    /** Closing holder was the current screen; session disposed and removed. */
    DISPOSED,
    /** Closing holder is not the current screen (superseded/stale): no-op. This is the Hub→Live regression guard. */
    IGNORED_STALE,
    /** Close arrived inside the synchronous {@code openInventory} window; expected, no-op. */
    IGNORED_TRANSITIONING,
    /** No session exists for the closing screen's owner. */
    NO_SESSION
}

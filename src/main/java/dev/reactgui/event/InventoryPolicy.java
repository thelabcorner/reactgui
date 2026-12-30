package dev.reactgui.event;

/**
 * Whether the player's own (bottom) inventory may be rearranged while a screen is open.
 * Frozen by contracts/api-v1 §6.
 */
public enum InventoryPolicy {
    /** Bottom inventory is fully locked while the screen is open (default, all v1 screens). */
    LOCKED,
    /** Plain non-shift bottom clicks may rearrange the player's own inventory; shift/collect/unknown/bundle never allowed. */
    FREE_PLAYER_INVENTORY
}

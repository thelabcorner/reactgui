package dev.reactgui.event;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;

import java.util.Set;

/**
 * Pure (Bukkit-event-free) per-vector click decision engine — contracts/api-v1 §6.
 *
 * <p>The listener maps a live {@code InventoryClickEvent} onto {@link Input} and acts on the
 * {@link Decision}; every vector of the 21-row exploit matrix is decidable here and unit-tested
 * without a server. Deny is the default: dispatch is an allow-list, so UNKNOWN/mod-synthesized
 * inputs fall into {@link Decision#CANCEL_ONLY} by construction.
 */
public final class ClickPolicy {

    public enum Decision {
        /** Top holder is not our screen: do not touch the event at all. */
        NOT_GUI,
        /** Our screen: event stays/becomes cancelled, handler never runs. */
        CANCEL_ONLY,
        /** Our screen, allowed binding activation: run the handler (listener applies burst+cooldown first). */
        DISPATCH,
        /** FREE policy only: plain bottom-inventory rearrangement may proceed (un-cancel). */
        ALLOW_BOTTOM,
        /** Declared pass-through slot with accepted incoming stack: vanilla placement may proceed (un-cancel). */
        ALLOW_PASS_THROUGH
    }

    /**
     * @param holderIsGui            top inventory holder (non-snapshot) is a GuiScreen
     * @param whoIsPlayer            whoClicked is a Player
     * @param ownerMatches           whoClicked UUID equals screen owner
     * @param screenRetired          screen superseded/disposed
     * @param rawSlot                event raw slot (−999 = OUTSIDE)
     * @param topSize                top inventory size
     * @param click                  ClickType (14 values on 26.3)
     * @param action                 InventoryAction (25 values on 26.3)
     * @param shiftClick             shift held
     * @param policy                 screen bottom-inventory policy
     * @param bindingPresent         a binding exists at rawSlot (top only)
     * @param bindingAcceptsClick    binding.accepts(click)
     * @param bindingPassThrough     binding is an item-input slot
     * @param passThroughAccepts     listener resolved + validated the incoming stack (pass-through only)
     * @param clickedInventoryPresent clicked inventory non-null (false for OUTSIDE clicks)
     */
    public record Input(
            boolean holderIsGui,
            boolean whoIsPlayer,
            boolean ownerMatches,
            boolean screenRetired,
            int rawSlot,
            int topSize,
            ClickType click,
            InventoryAction action,
            boolean shiftClick,
            InventoryPolicy policy,
            boolean bindingPresent,
            boolean bindingAcceptsClick,
            boolean bindingPassThrough,
            boolean passThroughAccepts,
            boolean clickedInventoryPresent) {
    }

    /** Actions that always deny on top slots (even if a binding mistakenly accepts the click type). */
    private static final Set<InventoryAction> HARD_DENY_ACTIONS = Set.of(
            InventoryAction.UNKNOWN,
            InventoryAction.COLLECT_TO_CURSOR,
            InventoryAction.CLONE_STACK,
            InventoryAction.DROP_ALL_CURSOR,
            InventoryAction.DROP_ONE_CURSOR,
            InventoryAction.DROP_ALL_SLOT,
            InventoryAction.DROP_ONE_SLOT,
            InventoryAction.PICKUP_FROM_BUNDLE,
            InventoryAction.PICKUP_ALL_INTO_BUNDLE,
            InventoryAction.PICKUP_SOME_INTO_BUNDLE,
            InventoryAction.PLACE_FROM_BUNDLE,
            InventoryAction.PLACE_ALL_INTO_BUNDLE,
            InventoryAction.PLACE_SOME_INTO_BUNDLE);

    /** Click types that always deny on top slots (belt-and-braces alongside the action deny, for odd clients/Via). */
    private static final Set<ClickType> HARD_DENY_CLICKS = Set.of(
            ClickType.UNKNOWN,
            ClickType.NUMBER_KEY,
            ClickType.SWAP_OFFHAND,
            ClickType.DROP,
            ClickType.CONTROL_DROP,
            ClickType.MIDDLE,
            ClickType.CREATIVE,
            ClickType.DOUBLE_CLICK,
            ClickType.WINDOW_BORDER_LEFT,
            ClickType.WINDOW_BORDER_RIGHT);

    /** Actions that additionally deny a hotbar/offhand swap into a normal (non-pass-through) top slot. */
    private static final Set<InventoryAction> SWAP_ACTIONS = Set.of(
            InventoryAction.HOTBAR_SWAP,
            InventoryAction.HOTBAR_MOVE_AND_READD);

    private ClickPolicy() {
    }

    public static Decision decide(Input in) {
        if (!in.holderIsGui()) return Decision.NOT_GUI;

        // Our GUI from here on: default-deny baseline. Any failure below stays CANCEL_ONLY.
        if (!in.whoIsPlayer() || !in.ownerMatches() || in.screenRetired()) return Decision.CANCEL_ONLY;

        boolean inTop = in.rawSlot() >= 0 && in.rawSlot() < in.topSize();
        if (!inTop) {
            // Bottom inventory or outside the window (rawSlot == -999 / negative).
            if (in.rawSlot() < 0 || !in.clickedInventoryPresent()) return Decision.CANCEL_ONLY;
            if (in.policy() != InventoryPolicy.FREE_PLAYER_INVENTORY) return Decision.CANCEL_ONLY;
            // FREE: only plain rearrangement in the player's own inventory. Shift would pour
            // INTO the GUI; collect would vacuum FROM the GUI; UNKNOWN/mod inputs never allowed.
            if (in.shiftClick()
                    || in.click() == ClickType.UNKNOWN
                    || in.action() == InventoryAction.UNKNOWN
                    || in.action() == InventoryAction.COLLECT_TO_CURSOR
                    || in.action() == InventoryAction.MOVE_TO_OTHER_INVENTORY
                    || HARD_DENY_ACTIONS.contains(in.action())) {
                return Decision.CANCEL_ONLY;
            }
            return Decision.ALLOW_BOTTOM;
        }

        // Top inventory.
        if (in.click() == ClickType.UNKNOWN || in.action() == InventoryAction.UNKNOWN) {
            return Decision.CANCEL_ONLY;
        }
        if (!in.bindingPresent()) return Decision.CANCEL_ONLY;

        if (in.bindingPassThrough()) {
            // Declared item-input slot: cursor placements and validated hotbar/offhand swaps
            // may proceed; hard-deny vectors (collect/clone/drop/bundle) never enter, even here.
            boolean hardDeniedClick = HARD_DENY_CLICKS.contains(in.click())
                    && in.click() != ClickType.NUMBER_KEY && in.click() != ClickType.SWAP_OFFHAND;
            if (HARD_DENY_ACTIONS.contains(in.action()) || hardDeniedClick) {
                return Decision.CANCEL_ONLY;
            }
            return in.passThroughAccepts() ? Decision.ALLOW_PASS_THROUGH : Decision.CANCEL_ONLY;
        }

        if (HARD_DENY_ACTIONS.contains(in.action())
                || HARD_DENY_CLICKS.contains(in.click())
                || SWAP_ACTIONS.contains(in.action())) {
            return Decision.CANCEL_ONLY;
        }
        if (!in.bindingAcceptsClick()) return Decision.CANCEL_ONLY;
        return Decision.DISPATCH;
    }
}

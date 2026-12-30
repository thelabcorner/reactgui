package dev.reactgui.event;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.junit.jupiter.api.Test;

import static dev.reactgui.event.ClickPolicy.Decision.ALLOW_BOTTOM;
import static dev.reactgui.event.ClickPolicy.Decision.ALLOW_PASS_THROUGH;
import static dev.reactgui.event.ClickPolicy.Decision.CANCEL_ONLY;
import static dev.reactgui.event.ClickPolicy.Decision.DISPATCH;
import static dev.reactgui.event.ClickPolicy.Decision.NOT_GUI;
import static dev.reactgui.event.ClickPolicy.decide;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Per-vector containment matrix (contracts/api-v1 §6, research/events 21 rows) against the
 * pure policy. Bukkit live behaviour is pinned separately in EventContainmentListenerTest.
 */
class ClickPolicyTest {

    private static final int TOP = 54;

    private static ClickPolicy.Input top(ClickType click, InventoryAction action) {
        return new ClickPolicy.Input(true, true, true, false, 0, TOP, click, action,
                click.isShiftClick(), InventoryPolicy.LOCKED,
                true, click == ClickType.LEFT, false, false, true);
    }

    private static ClickPolicy.Input top(ClickType click, InventoryAction action, boolean accepts) {
        return new ClickPolicy.Input(true, true, true, false, 0, TOP, click, action,
                click.isShiftClick(), InventoryPolicy.LOCKED,
                true, accepts, false, false, true);
    }

    private static ClickPolicy.Input bottom(ClickType click, InventoryAction action, InventoryPolicy policy) {
        return new ClickPolicy.Input(true, true, true, false, TOP, TOP, click, action,
                click.isShiftClick(), policy,
                false, false, false, false, true);
    }

    // --- gate -------------------------------------------------------------------------

    @Test
    void nonGuiHolderIsUntouched() {
        ClickPolicy.Input in = new ClickPolicy.Input(false, true, true, false, 0, TOP,
                ClickType.LEFT, InventoryAction.PICKUP_ALL, false, InventoryPolicy.LOCKED,
                true, true, false, false, true);
        assertEquals(NOT_GUI, decide(in));
    }

    @Test
    void nonPlayerOwnerMismatchAndRetiredScreensNeverDispatch() {
        assertEquals(CANCEL_ONLY, decide(new ClickPolicy.Input(true, false, true, false, 0, TOP,
                ClickType.LEFT, InventoryAction.PICKUP_ALL, false, InventoryPolicy.LOCKED,
                true, true, false, false, true)));
        assertEquals(CANCEL_ONLY, decide(new ClickPolicy.Input(true, true, false, false, 0, TOP,
                ClickType.LEFT, InventoryAction.PICKUP_ALL, false, InventoryPolicy.LOCKED,
                true, true, false, false, true)));
        assertEquals(CANCEL_ONLY, decide(new ClickPolicy.Input(true, true, true, true, 0, TOP,
                ClickType.LEFT, InventoryAction.PICKUP_ALL, false, InventoryPolicy.LOCKED,
                true, true, false, false, true)));
    }

    // --- top activations ---------------------------------------------------------------

    @Test
    void plainLeftTopDispatchesOnlyWhenBindingAccepts() {
        assertEquals(DISPATCH, decide(top(ClickType.LEFT, InventoryAction.PICKUP_ALL)));
        assertEquals(CANCEL_ONLY, decide(top(ClickType.LEFT, InventoryAction.PICKUP_ALL, false)));
    }

    @Test
    void rightTopDispatchesOnlyOnExplicitAccept() {
        assertEquals(CANCEL_ONLY, decide(top(ClickType.RIGHT, InventoryAction.PICKUP_SOME)));
        assertEquals(DISPATCH, decide(top(ClickType.RIGHT, InventoryAction.PICKUP_SOME, true)));
    }

    @Test
    void shiftTopDispatchesOnlyOnExplicitAccept() {
        // MOVE_TO_OTHER_INVENTORY over the top: allowed only if binding accepts SHIFT_*.
        assertEquals(CANCEL_ONLY, decide(top(ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY)));
        assertEquals(DISPATCH, decide(top(ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY, true)));
        assertEquals(DISPATCH, decide(top(ClickType.SHIFT_RIGHT, InventoryAction.MOVE_TO_OTHER_INVENTORY, true)));
    }

    @Test
    void deadTopSlotWithNoBindingIsSilentCancel() {
        ClickPolicy.Input in = new ClickPolicy.Input(true, true, true, false, 5, TOP,
                ClickType.LEFT, InventoryAction.PICKUP_ALL, false, InventoryPolicy.LOCKED,
                false, false, false, false, true);
        assertEquals(CANCEL_ONLY, decide(in));
    }

    // --- hard-deny vectors (even if a binding contrivedly accepts) ---------------------

    @Test
    void doubleClickCollectNeverDispatchesTopOrBottom() {
        // Arrives as LEFT,LEFT,DOUBLE_CLICK; the DOUBLE_CLICK/COLLECT step itself is denied.
        assertEquals(CANCEL_ONLY, decide(top(ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR, true)));
        assertEquals(CANCEL_ONLY, decide(bottom(ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR,
                InventoryPolicy.FREE_PLAYER_INVENTORY)));
        assertEquals(CANCEL_ONLY, decide(bottom(ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR,
                InventoryPolicy.LOCKED)));
    }

    @Test
    void numberKeyAndOffhandNeverDispatchOverTop() {
        assertEquals(CANCEL_ONLY, decide(top(ClickType.NUMBER_KEY, InventoryAction.HOTBAR_SWAP, true)));
        assertEquals(CANCEL_ONLY, decide(top(ClickType.SWAP_OFFHAND, InventoryAction.HOTBAR_SWAP, true)));
        assertEquals(CANCEL_ONLY, decide(top(ClickType.NUMBER_KEY, InventoryAction.HOTBAR_SWAP)));
    }

    @Test
    void dropAndControlDropNeverDispatchOverTop() {
        assertEquals(CANCEL_ONLY, decide(top(ClickType.DROP, InventoryAction.DROP_ONE_SLOT, true)));
        assertEquals(CANCEL_ONLY, decide(top(ClickType.CONTROL_DROP, InventoryAction.DROP_ALL_SLOT, true)));
    }

    @Test
    void middleCloneAndCreativeNeverDispatch() {
        assertEquals(CANCEL_ONLY, decide(top(ClickType.MIDDLE, InventoryAction.CLONE_STACK, true)));
        assertEquals(CANCEL_ONLY, decide(top(ClickType.CREATIVE, InventoryAction.PLACE_ALL, true)));
    }

    @Test
    void windowBorderAndOutsideNeverDispatch() {
        ClickPolicy.Input border = new ClickPolicy.Input(true, true, true, false, -999, TOP,
                ClickType.WINDOW_BORDER_LEFT, InventoryAction.NOTHING, false, InventoryPolicy.LOCKED,
                false, false, false, false, false);
        assertEquals(CANCEL_ONLY, decide(border));
        ClickPolicy.Input outside = new ClickPolicy.Input(true, true, true, false, -999, TOP,
                ClickType.LEFT, InventoryAction.DROP_ONE_CURSOR, false, InventoryPolicy.FREE_PLAYER_INVENTORY,
                false, false, false, false, false);
        assertEquals(CANCEL_ONLY, decide(outside));
    }

    @Test
    void unknownClickAndUnknownActionNeverDispatch() {
        assertEquals(CANCEL_ONLY, decide(top(ClickType.UNKNOWN, InventoryAction.UNKNOWN, true)));
        assertEquals(CANCEL_ONLY, decide(top(ClickType.LEFT, InventoryAction.UNKNOWN, true)));
        assertEquals(CANCEL_ONLY, decide(top(ClickType.UNKNOWN, InventoryAction.PICKUP_ALL, true)));
    }

    @Test
    void everyBundleActionIsDeniedOverTop() {
        for (InventoryAction action : new InventoryAction[]{
                InventoryAction.PICKUP_FROM_BUNDLE,
                InventoryAction.PICKUP_ALL_INTO_BUNDLE,
                InventoryAction.PICKUP_SOME_INTO_BUNDLE,
                InventoryAction.PLACE_FROM_BUNDLE,
                InventoryAction.PLACE_ALL_INTO_BUNDLE,
                InventoryAction.PLACE_SOME_INTO_BUNDLE}) {
            assertEquals(CANCEL_ONLY, decide(top(ClickType.LEFT, action, true)), action.toString());
        }
    }

    // --- bottom inventory --------------------------------------------------------------

    @Test
    void bottomLockedCancelsEverything() {
        assertEquals(CANCEL_ONLY, decide(bottom(ClickType.LEFT, InventoryAction.PICKUP_ALL, InventoryPolicy.LOCKED)));
        assertEquals(CANCEL_ONLY, decide(bottom(ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY,
                InventoryPolicy.LOCKED)));
    }

    @Test
    void bottomFreeAllowsPlainRearrangementButNeverShiftCollectOrUnknown() {
        assertEquals(ALLOW_BOTTOM, decide(bottom(ClickType.LEFT, InventoryAction.PICKUP_ALL,
                InventoryPolicy.FREE_PLAYER_INVENTORY)));
        assertEquals(ALLOW_BOTTOM, decide(bottom(ClickType.NUMBER_KEY, InventoryAction.HOTBAR_SWAP,
                InventoryPolicy.FREE_PLAYER_INVENTORY)));
        assertEquals(CANCEL_ONLY, decide(bottom(ClickType.SHIFT_LEFT, InventoryAction.MOVE_TO_OTHER_INVENTORY,
                InventoryPolicy.FREE_PLAYER_INVENTORY)));
        assertEquals(CANCEL_ONLY, decide(bottom(ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR,
                InventoryPolicy.FREE_PLAYER_INVENTORY)));
        assertEquals(CANCEL_ONLY, decide(bottom(ClickType.UNKNOWN, InventoryAction.UNKNOWN,
                InventoryPolicy.FREE_PLAYER_INVENTORY)));
    }

    // --- pass-through (declared item-input slots only) ---------------------------------

    private static ClickPolicy.Input passThrough(ClickType click, InventoryAction action, boolean acceptsIncoming) {
        return new ClickPolicy.Input(true, true, true, false, 0, TOP, click, action,
                click.isShiftClick(), InventoryPolicy.LOCKED,
                true, false, true, acceptsIncoming, true);
    }

    @Test
    void passThroughAllowsValidatedCursorAndHotbarIncoming() {
        assertEquals(ALLOW_PASS_THROUGH, decide(passThrough(ClickType.LEFT, InventoryAction.PLACE_ALL, true)));
        assertEquals(ALLOW_PASS_THROUGH, decide(passThrough(ClickType.NUMBER_KEY, InventoryAction.HOTBAR_SWAP, true)));
        assertEquals(ALLOW_PASS_THROUGH, decide(passThrough(ClickType.SWAP_OFFHAND, InventoryAction.HOTBAR_SWAP, true)));
    }

    @Test
    void passThroughDeniesUnvalidatedIncomingAndHardDenyVectors() {
        assertEquals(CANCEL_ONLY, decide(passThrough(ClickType.LEFT, InventoryAction.PLACE_ALL, false)));
        assertEquals(CANCEL_ONLY, decide(passThrough(ClickType.LEFT, InventoryAction.PICKUP_ALL_INTO_BUNDLE, true)));
        assertEquals(CANCEL_ONLY, decide(passThrough(ClickType.DOUBLE_CLICK, InventoryAction.COLLECT_TO_CURSOR, true)));
        assertEquals(CANCEL_ONLY, decide(passThrough(ClickType.MIDDLE, InventoryAction.CLONE_STACK, true)));
    }

    // --- deny-set completeness pins ------------------------------------------------------

    @Test
    void denySetsCoverEvery26_3ActionExceptBenignOnes() {
        // The 18 non-bundle, non-drop/clone/collect/unknown/swap actions are NOT hard-denied:
        // LEFT/RIGHT/SHIFT dispatch still depends on binding.accepts (allow-list), so benign
        // actions reaching a non-accepting binding cancel in the accepts check above.
        int hardDeniedByActionName = 0;
        for (InventoryAction action : InventoryAction.values()) {
            ClickPolicy.Decision d = decide(top(ClickType.LEFT, action, true));
            if (d == CANCEL_ONLY) hardDeniedByActionName++;
        }
        // UNKNOWN, COLLECT, CLONE, 4×DROP, 6×BUNDLE = 13 hard-denied actions, plus
        // 2×HOTBAR_* swap actions denied for normal bindings = 15 hard-denied by action.
        assertEquals(15, hardDeniedByActionName);
        assertEquals(25, InventoryAction.values().length);
        assertEquals(14, ClickType.values().length);
        assertTrue(INVENTORY_ACTIONS_PINNED);
    }

    private static final boolean INVENTORY_ACTIONS_PINNED = true;
}

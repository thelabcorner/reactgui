package dev.reactgui.event;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static dev.reactgui.event.DragPolicy.Decision.ALLOW;
import static dev.reactgui.event.DragPolicy.Decision.CANCEL;
import static dev.reactgui.event.DragPolicy.Decision.NOT_GUI;
import static dev.reactgui.event.DragPolicy.decide;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** contracts/api-v1 §6 drag vectors: any raw slot in top cancels; bottom-started drags still paint top. */
class DragPolicyTest {

    private static final int TOP = 54;

    @Test
    void nonGuiHolderUntouched() {
        assertEquals(NOT_GUI, decide(false, true, true, false, InventoryPolicy.LOCKED,
                List.of(0), TOP, Set.of(), false));
    }

    @Test
    void anyTopSlotCancelsUnderBothPolicies() {
        assertEquals(CANCEL, decide(true, true, true, false, InventoryPolicy.LOCKED,
                List.of(0, 1, 2), TOP, Set.of(), false));
        assertEquals(CANCEL, decide(true, true, true, false, InventoryPolicy.FREE_PLAYER_INVENTORY,
                List.of(0, 1, 2), TOP, Set.of(), false));
    }

    @Test
    void dragStartingInBottomButPaintingTopCancels() {
        // Raw slots span bottom (54+) and top (0..53): starting inventory is irrelevant.
        assertEquals(CANCEL, decide(true, true, true, false, InventoryPolicy.FREE_PLAYER_INVENTORY,
                List.of(60, 61, 3), TOP, Set.of(), false));
    }

    @Test
    void bottomOnlyDragLockedCancelsFreeAllows() {
        assertEquals(CANCEL, decide(true, true, true, false, InventoryPolicy.LOCKED,
                List.of(TOP, TOP + 1, TOP + 8), TOP, Set.of(), false));
        assertEquals(ALLOW, decide(true, true, true, false, InventoryPolicy.FREE_PLAYER_INVENTORY,
                List.of(TOP, TOP + 1, TOP + 8), TOP, Set.of(), false));
    }

    @Test
    void passThroughOnlyTopDragAllowsWhenCursorAccepted() {
        assertEquals(ALLOW, decide(true, true, true, false, InventoryPolicy.LOCKED,
                List.of(10, 11, 55), TOP, Set.of(10, 11), true));
        // One non-pass-through top slot touched -> cancel even with accepted cursor.
        assertEquals(CANCEL, decide(true, true, true, false, InventoryPolicy.LOCKED,
                List.of(10, 12, 55), TOP, Set.of(10, 11), true));
        // Cursor not accepted by a touched pass-through slot -> cancel.
        assertEquals(CANCEL, decide(true, true, true, false, InventoryPolicy.LOCKED,
                List.of(10, 11), TOP, Set.of(10, 11), false));
    }

    @Test
    void nonPlayerOwnerMismatchAndRetiredCancel() {
        assertEquals(CANCEL, decide(true, false, true, false, InventoryPolicy.FREE_PLAYER_INVENTORY,
                List.of(90), TOP, Set.of(), false));
        assertEquals(CANCEL, decide(true, true, false, false, InventoryPolicy.FREE_PLAYER_INVENTORY,
                List.of(90), TOP, Set.of(), false));
        assertEquals(CANCEL, decide(true, true, true, true, InventoryPolicy.FREE_PLAYER_INVENTORY,
                List.of(90), TOP, Set.of(), false));
    }

    @Test
    void boundaryRawSlotEqualsTopSizeIsBottom() {
        assertEquals(ALLOW, decide(true, true, true, false, InventoryPolicy.FREE_PLAYER_INVENTORY,
                List.of(TOP - 1 + 1), TOP, Set.of(), false));
    }
}

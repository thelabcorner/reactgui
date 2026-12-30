package dev.reactgui.event;

import java.util.Collection;
import java.util.Set;

/**
 * Pure drag decision — contracts/api-v1 §6. A drag fires no click event, and a drag that
 * <em>starts</em> in the bottom inventory can still paint top slots, so every raw slot is
 * inspected against the top size (never the clicked inventory, never the first slot).
 */
public final class DragPolicy {

    public enum Decision {
        /** Top holder is not our screen: do not touch the event. */
        NOT_GUI,
        CANCEL,
        /** Bottom-only drag under FREE policy, or a pass-through-only top drag with accepted cursor. */
        ALLOW
    }

    private DragPolicy() {
    }

    /**
     * @param holderIsGui             top holder is a GuiScreen
     * @param whoIsPlayer             whoClicked is a Player
     * @param ownerMatches            whoClicked UUID equals screen owner
     * @param screenRetired           screen superseded/disposed
     * @param policy                  screen bottom-inventory policy
     * @param rawSlots                every raw slot the drag touches (top: 0..topSize-1, bottom: ≥topSize)
     * @param topSize                 top inventory size
     * @param passThroughSlots        raw top slots declared as item inputs
     * @param passThroughAcceptsCursor listener validated the old cursor against every touched pass-through slot
     */
    public static Decision decide(boolean holderIsGui, boolean whoIsPlayer, boolean ownerMatches,
                                  boolean screenRetired, InventoryPolicy policy,
                                  Collection<Integer> rawSlots, int topSize,
                                  Set<Integer> passThroughSlots, boolean passThroughAcceptsCursor) {
        if (!holderIsGui) return Decision.NOT_GUI;
        if (!whoIsPlayer || !ownerMatches || screenRetired) return Decision.CANCEL;

        boolean touchesTop = false;
        for (Integer raw : rawSlots) {
            if (raw != null && raw >= 0 && raw < topSize) {
                touchesTop = true;
                if (!passThroughAcceptsCursor || passThroughSlots == null || !passThroughSlots.contains(raw)) {
                    return Decision.CANCEL;
                }
            }
        }
        if (!touchesTop) {
            return policy == InventoryPolicy.FREE_PLAYER_INVENTORY ? Decision.ALLOW : Decision.CANCEL;
        }
        // Every touched top slot is an accepting pass-through (loop above returned otherwise).
        return Decision.ALLOW;
    }
}

package dev.reactgui.event;

import dev.reactgui.Binding;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.Map;
import java.util.UUID;

/**
 * Minimal screen SPI owned by the event slice (contracts/api-v1 §4/§6).
 *
 * <p>Identity is the holder instance itself: routing is {@code getHolder(false) instanceof GuiScreen},
 * never title/name/current-item matching. The sessions lane owns concrete screens, the session
 * registry and generation minting; this interface is the seam the containment listener routes on.
 * Implementations must return a stable {@link #bindings()} map for the current generation
 * (slot → binding, raw top-inventory slots) and must not let user code mutate it from handlers.
 */
public interface GuiScreen extends InventoryHolder {

    /** Player who owns this screen instance; clicks from anyone else are denied (still cancelled). */
    UUID ownerId();

    /** Generation stamp minted by the sessions lane; bumped on every navigation/dispose. */
    long generation();

    /**
     * Slot → binding map for top-inventory raw slots — the single {@link Binding} type
     * (ADR-0002; the former SlotBinding is deleted). Slots absent are dead (cancel-only).
     */
    Map<Integer, Binding> bindings();

    /** Binding at a raw top slot, or {@code null} for dead space. */
    default Binding bindingAt(int rawSlot) {
        Map<Integer, Binding> map = bindings();
        return map == null ? null : map.get(rawSlot);
    }

    /** Bottom-inventory policy; default {@link InventoryPolicy#LOCKED}. */
    default InventoryPolicy policy() {
        return InventoryPolicy.LOCKED;
    }

    /** True once this screen has been superseded/disposed; retired screens never dispatch. */
    default boolean retired() {
        return false;
    }

    /** Stable log identifier (gui id in SEVERE logs). Never used for routing. */
    default String screenId() {
        return getClass().getSimpleName();
    }

    @Override
    Inventory getInventory();
}

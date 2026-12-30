package dev.reactgui.gui;

import java.util.Objects;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * The ONLY write surface a flush may use (contracts/api-v1 §2): one method,
 * {@code setItem}. There is deliberately no open/close/resync operation on
 * this interface, which makes the no-reopen invariant structural rather
 * than conventional. {@code stack == null} clears the slot.
 */
public interface SlotWriter {

    void setItem(int slot, ItemStack stack);

    /** Production adapter: top-inventory writes only. */
    static SlotWriter inventory(Inventory inventory) {
        return new InventorySlotWriter(Objects.requireNonNull(inventory, "inventory"));
    }

    final class InventorySlotWriter implements SlotWriter {
        private final Inventory inventory;

        public InventorySlotWriter(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public void setItem(int slot, ItemStack stack) {
            inventory.setItem(slot, stack);
        }

        public Inventory inventory() {
            return inventory;
        }
    }
}

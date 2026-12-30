package dev.reactgui.event;

import dev.reactgui.ClickCtx;
import dev.reactgui.RenderPlan;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Live (Bukkit) implementation of the single {@link ClickCtx} contract (ADR-0002).
 * Created per dispatched activation by {@link EventContainmentListener}; handlers
 * receive this type through the root interface. {@code navigate}/{@code back} forward
 * to the listener's {@link NavigationPort}; {@code close()} is a deferred,
 * revalidated close (token-checked by {@link EventContainmentListener#defer}).
 */
final class BukkitClickCtx implements ClickCtx {

    private final Player viewer;
    private final GuiScreen screen;
    private final int rawSlot;
    private final ClickType click;
    private final InventoryAction action;
    private final EventContainmentListener listener;

    BukkitClickCtx(Player viewer, GuiScreen screen, int rawSlot, ClickType click,
                   InventoryAction action, EventContainmentListener listener) {
        this.viewer = viewer;
        this.screen = screen;
        this.rawSlot = rawSlot;
        this.click = click;
        this.action = action;
        this.listener = listener;
    }

    @Override public UUID viewerId() { return viewer.getUniqueId(); }
    @Override public Player viewer() { return viewer; }
    @Override public int slot() { return rawSlot; }
    @Override public ClickType click() { return click; }
    @Override public InventoryAction action() { return action; }
    @Override public boolean shift() { return click != null && click.isShiftClick(); }

    /** Raw slot across top+bottom inventories (same value as {@link #slot()}). */
    int rawSlot() { return rawSlot; }

    GuiScreen screen() { return screen; }

    @Override public void navigate(String screenId, Supplier<RenderPlan> next) {
        listener.navigationPort().navigate(viewer, screenId, next);
    }

    @Override public void back() {
        listener.navigationPort().back(viewer);
    }

    @Override public void close() {
        // Token-checked deferred close: defer() revalidates online + exact screen
        // instance + generation before running, so a queued close for screen A can
        // never close its replacement B (contracts §4 R2 seam).
        defer(() -> {
            if (viewer.isOnline()) viewer.closeInventory();
        });
    }

    @Override public void deny(String miniMessageReason) {
        listener.denyFeedback(viewer, miniMessageReason);
    }

    @Override public boolean submit(String idempotencyKey, Runnable action) {
        return listener.submitOnce(viewer, screen, rawSlot, idempotencyKey, action);
    }

    @Override public void defer(Runnable task) {
        listener.defer(viewer, screen, task);
    }
}

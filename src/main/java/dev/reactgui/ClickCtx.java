package dev.reactgui;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * What a click handler may do (contracts/api-v1 S6). Handlers mutate STATE only;
 * navigation is deferred one entity-tick and revalidated by the runtime, and
 * rendering happens at flush — user code never touches an Inventory.
 */
public interface ClickCtx {
    UUID viewerId();
    int slot();
    ClickType click();
    boolean shift();

    /**
     * The Bukkit player behind this click (live dispatch only). Headless runtimes that
     * have no Player return {@code null} (the default); handlers that need the player
     * must null-check. THE single ClickCtx type (ADR-0002): the former event-lane
     * ClickCtx class is deleted, and {@code dev.reactgui.event.BukkitClickCtx} is its
     * live implementation.
     */
    default Player viewer() { return null; }

    /** InventoryAction of the dispatched click; UNKNOWN on headless runtimes (default). */
    default InventoryAction action() { return InventoryAction.UNKNOWN; }

    /**
     * Schedule {@code task} for the next entity tick, revalidated against the issuing
     * screen (online + still holder + generation unchanged). Live runtimes override;
     * the default runs inline (headless tests that model deferral explicitly override).
     */
    default void defer(Runnable task) { task.run(); }

    /** Deferred, generation-checked navigation (swap happens in the deferred task). */
    void navigate(String screenId, Supplier<RenderPlan> next);

    /** Pop the session back-stack (factory-supplied, fresh render). */
    void back();

    /** Token-checked deferred close: a queued close for screen A never closes replacement B. */
    void close();

    /**
     * Explain a refused action in-GUI: actionbar reason + error sound.
     * Wired by the runtime; silent failure on locked buttons is forbidden.
     */
    void deny(String miniMessageReason);

    /**
     * Idempotent execution with retained-key TTL (ADR-0002 M7, incident I1):
     * runs {@code action} at most once per (viewer,key) while in flight
     * (double-click LEFT,LEFT,DOUBLE_CLICK absorbed). On completion — success
     * <em>or throw</em> — the key is retained for 5 minutes (absolute, cap 4096):
     * a retry inside the TTL replays (returns {@code false}, never re-executes),
     * so a post-charge throw can never double-charge on retry. The key is never
     * wedged (in-flight always clears); after TTL, re-execution is observable.
     * Receipts refresh from aggregate state, not from re-running the action (D3).
     *
     * @return true if the action executed
     */
    boolean submit(String idempotencyKey, Runnable action);
}

package dev.reactgui.event;

import dev.reactgui.Binding;
import dev.reactgui.SubmitGuard;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The default-deny perimeter (contracts/api-v1 §6, ADR-0002 unification): one listener
 * for the whole plugin, routing on the single binding type ({@code dev.reactgui.Binding})
 * and dispatching through the single {@code dev.reactgui.ClickCtx} contract
 * ({@link BukkitClickCtx} is its live implementation).
 *
 * <p>Routing is holder identity only — {@code (GuiScreen) top.getHolder(false)} — never title,
 * item name, material or current-item matching (spoofable via anvil renames). On any event whose
 * top holder is a {@link GuiScreen} the event is cancelled <em>first</em>, before owner checks,
 * cooldowns or handlers, so an exception below can never leave a dupe window open. The pure
 * decision engines ({@link ClickPolicy}/{@link DragPolicy}) then decide deny vs dispatch vs the
 * two narrow un-cancel paths (FREE bottom rearrangement, validated pass-through slots).
 *
 * <p>Cooldowns here are UX guards (per-player 65 ms burst throttle + per-(screen,generation,slot)
 * binding cooldown); the security control is idempotent handlers via {@code ClickCtx.submit}
 * (backed by the shared {@link SubmitGuard}). Handler failures are contained at this boundary
 * (log + actionbar + error sound, screen stays open and consistent); render/flush failures
 * fail-close per session in the reconciler (TickBatcher FlushResult.failed → sessions closes
 * that session only) — the split is deliberate (ADR A17).
 *
 * <p>Pass-through return ownership (ADR-0002): this listener — the only component that knows
 * pass-through semantics — returns pass-through slot contents on close, quit and disable by
 * claiming the slot first ({@code setItem(slot, null)}) and then giving (inventory, then drop
 * leftovers). Claim-first makes the return idempotent: a second sweep (close after disable,
 * quit after close) sees an empty slot and does nothing, so it can never double-return.
 * Sessions dispose deliberately does NOT sweep (confirmed with the sessions lane).
 */
public final class EventContainmentListener implements Listener {

    /** Per-player burst throttle: silently drop activations faster than this (macro/mod packet spam). */
    static final long BURST_THROTTLE_NANOS = 65L * 1_000_000L;

    private static final NavigationPort UNWIRED_PORT = new NavigationPort() {
        @Override public void navigate(Player viewer, String screenId, java.util.function.Supplier<dev.reactgui.RenderPlan> next) {
            throw new IllegalStateException("NavigationPort not wired: navigate(" + screenId + ") has no runtime");
        }

        @Override public void back(Player viewer) {
            throw new IllegalStateException("NavigationPort not wired: back() has no runtime");
        }
    };

    private final JavaPlugin plugin;
    private final Logger log;
    private final NavigationPort navigationPort;
    private final SubmitGuard submitGuard = new SubmitGuard();
    private final Map<UUID, Long> lastBurstNanos = new ConcurrentHashMap<>();
    private final Map<String, Long> lastDispatchNanos = new ConcurrentHashMap<>();

    public EventContainmentListener(JavaPlugin plugin) {
        this(plugin, plugin.getLogger(), UNWIRED_PORT);
    }

    public EventContainmentListener(JavaPlugin plugin, Logger log) {
        this(plugin, log, UNWIRED_PORT);
    }

    /**
     * @param navigationPort successor/back resolution supplied by the sessions/dx runtime;
     *                       required in production (the default port fails loud → contained)
     */
    public EventContainmentListener(JavaPlugin plugin, Logger log, NavigationPort navigationPort) {
        this.plugin = plugin;
        this.log = Objects.requireNonNull(log, "log");
        this.navigationPort = Objects.requireNonNull(navigationPort, "navigationPort");
    }

    NavigationPort navigationPort() {
        return navigationPort;
    }

    public void register() {
        Objects.requireNonNull(plugin, "plugin required to register");
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    // ----------------------------------------------------------------------------------
    // Click perimeter
    // ----------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder(false) instanceof GuiScreen screen)) return;

        event.setCancelled(true); // FIRST — before any other logic (default-deny).

        if (!(event.getWhoClicked() instanceof Player player)) return;

        int rawSlot = event.getRawSlot();
        int topSize = top.getSize();
        Binding binding = rawSlot >= 0 ? screen.bindingAt(rawSlot) : null;

        boolean passThroughAccepts = false;
        if (binding != null && binding.passThrough()) {
            ItemStack incoming = resolveIncoming(player, event);
            passThroughAccepts = binding.acceptsIncoming(incoming);
        }

        ClickPolicy.Decision decision = ClickPolicy.decide(new ClickPolicy.Input(
                true,
                true,
                screen.ownerId().equals(player.getUniqueId()),
                screen.retired(),
                rawSlot,
                topSize,
                event.getClick(),
                event.getAction(),
                event.isShiftClick(),
                screen.policy(),
                binding != null,
                binding != null && binding.accepts(event.getClick()),
                binding != null && binding.passThrough(),
                passThroughAccepts,
                event.getClickedInventory() != null));

        switch (decision) {
            case NOT_GUI -> {
                // Unreachable (holder gate above), kept for exhaustiveness.
            }
            case ALLOW_BOTTOM, ALLOW_PASS_THROUGH -> event.setCancelled(false);
            case CANCEL_ONLY -> scheduleCreativeResync(player, screen, event);
            case DISPATCH -> dispatch(player, screen, binding, event);
        }
    }

    private void dispatch(Player player, GuiScreen screen, Binding binding, InventoryClickEvent event) {
        // Binding is non-null + accepting here (policy guaranteed it); handler may still be null
        // for defensive copies — treat as dead input, silently.
        if (binding == null || binding.handler() == null) return;

        long now = System.nanoTime();
        UUID who = player.getUniqueId();
        Long lastBurst = lastBurstNanos.get(who);
        if (lastBurst != null && now - lastBurst < BURST_THROTTLE_NANOS) return;
        lastBurstNanos.put(who, now);

        long cooldown = binding.cooldownMillis();
        if (cooldown > 0) {
            // Per-(player,slot) only — never per-generation: generation-stamped keys leaked
            // one entry per navigation forever (pentest V14). A 120–700 ms cooldown spanning
            // a navigation boundary is harmless UX; unbounded map growth is not.
            String key = who.toString() + '|' + event.getRawSlot();
            Long last = lastDispatchNanos.get(key);
            if (last != null && now - last < cooldown * 1_000_000L) return;
            lastDispatchNanos.put(key, now);
        }

        dev.reactgui.ClickCtx ctx = new BukkitClickCtx(
                player, screen, event.getRawSlot(), event.getClick(), event.getAction(), this);
        try {
            binding.handler().accept(ctx);
        } catch (Exception ex) {
            containedFailure(player, screen.screenId(), event.getRawSlot(), "click handler", ex);
        }
    }

    /** Creative clone/give of a GUI icon must be resynced: the client already predicted it. */
    private void scheduleCreativeResync(Player player, GuiScreen screen, InventoryClickEvent event) {
        boolean creativeVector = event.getClick() == ClickType.CREATIVE
                || event.getClick() == ClickType.MIDDLE
                || event.getAction() == InventoryAction.CLONE_STACK;
        if (creativeVector && player.getGameMode() == GameMode.CREATIVE) {
            defer(player, screen, () -> {
                if (player.isOnline()) player.updateInventory();
            });
        }
    }

    /**
     * Resolve the stack that would enter a pass-through slot. Number-key/offhand swaps are
     * resolved through the −1 guard ({@code getItem(-1)} throws): −1 means the offhand.
     */
    static ItemStack resolveIncoming(Player player, InventoryClickEvent event) {
        return switch (event.getAction()) {
            case PLACE_ALL, PLACE_SOME, PLACE_ONE, SWAP_WITH_CURSOR,
                    PLACE_ALL_INTO_BUNDLE, PLACE_SOME_INTO_BUNDLE -> event.getCursor();
            case HOTBAR_SWAP, HOTBAR_MOVE_AND_READD -> {
                int btn = event.getHotbarButton();
                yield btn == -1 ? player.getInventory().getItemInOffHand()
                        : (btn >= 0 && btn <= 8 ? player.getInventory().getItem(btn) : null);
            }
            default -> null;
        };
    }

    // ----------------------------------------------------------------------------------
    // Drag perimeter
    // ----------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onDrag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder(false) instanceof GuiScreen screen)) return;

        event.setCancelled(true); // FIRST.

        if (!(event.getWhoClicked() instanceof Player player)) return;

        int topSize = top.getSize();
        java.util.Set<Integer> passThroughSlots = new java.util.HashSet<>();
        boolean passThroughAcceptsCursor = true;
        for (Integer raw : event.getRawSlots()) {
            if (raw != null && raw >= 0 && raw < topSize) {
                Binding binding = screen.bindingAt(raw);
                if (binding != null && binding.passThrough()) {
                    passThroughSlots.add(raw);
                    if (!binding.acceptsIncoming(event.getOldCursor())) passThroughAcceptsCursor = false;
                }
            }
        }

        DragPolicy.Decision decision = DragPolicy.decide(
                true,
                true,
                screen.ownerId().equals(player.getUniqueId()),
                screen.retired(),
                screen.policy(),
                event.getRawSlots(),
                topSize,
                passThroughSlots,
                passThroughAcceptsCursor);

        if (decision == DragPolicy.Decision.ALLOW) event.setCancelled(false);
    }

    // ----------------------------------------------------------------------------------
    // Pass-through return on close / quit / disable (claim-first, idempotent)
    // ----------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder(false) instanceof GuiScreen screen)) return;
        returnPassThroughContents(player, screen, top);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        try {
            Inventory top = player.getOpenInventory().getTopInventory();
            if (top.getHolder(false) instanceof GuiScreen screen) {
                returnPassThroughContents(player, screen, top);
            }
        } catch (RuntimeException ex) {
            log.log(Level.SEVERE, "GUI pass-through return on quit failed player=" + player.getName(), ex);
        }
        evictPlayerState(player.getUniqueId());
    }

    /** Drop burst/cooldown state for a departed player (bounds both maps to live viewers). */
    private void evictPlayerState(UUID playerId) {
        lastBurstNanos.remove(playerId);
        String prefix = playerId.toString() + '|';
        lastDispatchNanos.keySet().removeIf(k -> k.startsWith(prefix));
    }

    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        if (plugin == null || !Objects.equals(plugin, event.getPlugin())) return;
        java.util.Collection<? extends Player> online;
        try {
            online = Bukkit.getOnlinePlayers();
        } catch (RuntimeException ex) {
            log.log(Level.SEVERE, "GUI pass-through return on disable: online-player snapshot failed", ex);
            return;
        }
        for (Player player : online) {
            try {
                Inventory top = player.getOpenInventory().getTopInventory();
                if (top.getHolder(false) instanceof GuiScreen screen) {
                    returnPassThroughContents(player, screen, top);
                }
            } catch (RuntimeException ex) {
                log.log(Level.SEVERE, "GUI pass-through return on disable failed player=" + player.getName(), ex);
            }
        }
    }

    /**
     * Return every pass-through slot's contents to the owner: claim the slot FIRST
     * ({@code setItem(slot, null)} — a second sweep then sees empty and no-ops, so
     * close→quit→disable sequences can never double-return), then give via inventory
     * with dropped leftovers. Failures are logged SEVERE per item, never swallowed;
     * a failed give after a successful claim is reported, not hidden.
     */
    void returnPassThroughContents(Player player, GuiScreen screen, Inventory top) {
        if (player == null || screen == null || top == null) return;
        if (!screen.ownerId().equals(player.getUniqueId())) return;
        for (Map.Entry<Integer, Binding> entry : screen.bindings().entrySet()) {
            Binding binding = entry.getValue();
            if (binding == null || !binding.passThrough()) continue;
            int slot = entry.getKey();
            ItemStack item;
            try {
                item = top.getItem(slot);
                if (item == null) continue;
                top.setItem(slot, null); // claim FIRST (idempotency anchor)
            } catch (RuntimeException ex) {
                log.log(Level.SEVERE,
                        "GUI pass-through claim failed: gui=" + screen.screenId() + " slot=" + slot
                                + " player=" + player.getName(), ex);
                continue;
            }
            try {
                Map<Integer, ItemStack> leftover = player.getInventory().addItem(item);
                for (ItemStack rest : leftover.values()) {
                    if (rest != null) player.getWorld().dropItemNaturally(player.getLocation(), rest);
                }
            } catch (RuntimeException ex) {
                log.log(Level.SEVERE,
                        "GUI pass-through return failed (item claimed from slot "
                                + slot + ", may be lost): gui=" + screen.screenId()
                                + " player=" + player.getName(), ex);
            }
        }
    }

    // ----------------------------------------------------------------------------------
    // ClickCtx services: submit-once + deferred revalidated scheduling
    // ----------------------------------------------------------------------------------

    boolean submitOnce(Player player, GuiScreen screen, int rawSlot, String idempotencyKey, Runnable task) {
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(task, "task");
        try {
            // Viewer-scoped retained-key guard (ADR-0002 M7): duplicate in flight and
            // completed-key replay within TTL both return false without re-executing.
            return submitGuard.trySubmit(player.getUniqueId(), idempotencyKey, task);
        } catch (Exception ex) {
            // SubmitGuard retained the key despite the throw (ambiguous-failure safety);
            // contain + surface here so the player gets calm feedback (incident I1).
            // A retry within TTL replays (false) — never re-executes, never wedged.
            containedFailure(player, screen.screenId(), rawSlot, "submit", ex);
            return true; // executed (and contained)
        }
    }

    /**
     * Next entity tick, revalidated: player online, exactly this screen still the open top
     * holder, generation unchanged, not retired. A retired scheduler runs neither callback
     * and returns null — the deferred task simply never fires (correct fail-closed).
     */
    void defer(Player player, GuiScreen screen, Runnable task) {
        long generation = screen.generation();
        player.getScheduler().run(plugin, scheduled -> {
            if (!player.isOnline()) return;
            if (!(player.getOpenInventory().getTopInventory().getHolder(false) instanceof GuiScreen current)) return;
            if (current != screen || current.generation() != generation || current.retired()) return;
            try {
                task.run();
            } catch (Exception ex) {
                containedFailure(player, screen.screenId(), -1, "deferred task", ex);
            }
        }, () -> {
            // retired: entity gone before execution — drop silently (session dispose owns cleanup)
        });
    }

    // ----------------------------------------------------------------------------------
    // Contained failure feedback (never throws, never leaks stack traces to the player)
    // ----------------------------------------------------------------------------------

    /** Denial feedback for {@code ClickCtx.deny(String)}: actionbar reason + denial sound, no SEVERE log. */
    void denyFeedback(Player player, String reason) {
        try {
            player.sendActionBar(Component.text(reason == null || reason.isBlank() ? "Not available." : reason,
                    NamedTextColor.RED));
        } catch (RuntimeException feedbackFailure) {
            log.log(Level.FINE, "GUI deny actionbar feedback failed", feedbackFailure);
        }
        try {
            player.playSound(
                    Sound.sound(net.kyori.adventure.key.Key.key("minecraft", "entity.villager.no"),
                            Sound.Source.MASTER, 0.6f, 0.8f),
                    Sound.Emitter.self());
        } catch (RuntimeException feedbackFailure) {
            log.log(Level.FINE, "GUI deny sound feedback failed", feedbackFailure);
        }
    }

    private void containedFailure(Player player, String screenId, int rawSlot, String phase, Exception ex) {
        log.log(Level.SEVERE,
                "GUI " + phase + " failed: gui=" + screenId + " slot=" + rawSlot + " player=" + player.getName(), ex);
        try {
            player.sendActionBar(Component.text("Something went wrong. It has been logged.", NamedTextColor.RED));
        } catch (RuntimeException feedbackFailure) {
            log.log(Level.FINE, "GUI failure actionbar feedback failed", feedbackFailure);
        }
        try {
            player.playSound(
                    Sound.sound(net.kyori.adventure.key.Key.key("minecraft", "entity.villager.no"),
                            Sound.Source.MASTER, 0.6f, 0.8f),
                    Sound.Emitter.self());
        } catch (RuntimeException feedbackFailure) {
            log.log(Level.FINE, "GUI failure sound feedback failed", feedbackFailure);
        }
    }
}

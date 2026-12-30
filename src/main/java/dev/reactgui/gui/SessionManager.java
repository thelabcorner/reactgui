package dev.reactgui.gui;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Thin Bukkit adapter over {@link SessionRegistry} (contracts/api-v1 §4).
 * Owns entity-scheduler navigation (deferred swap-current, ESC-abort per D1,
 * cancelled-open dispose per D2), MONITOR close handling with
 * {@code getHolder(false)} (Reason is telemetry only), quit purge, and
 * disable shutdown. Click/drag handling stays with the events listener;
 * its seam is {@link #isCurrentScreen(UUID, GuiScreen)} plus these handlers.
 * <p>
 * The deferred navigation task re-fetches the session from the registry and
 * never captures it (capturing is the gui-skill template's orphan-session flaw).
 */
public final class SessionManager implements Listener {
    private final JavaPlugin plugin;
    private final SessionRegistry registry = new SessionRegistry();
    private volatile Consumer<UUID> cacheEvictionHook;
    private volatile Consumer<NavToken> initialPaintHook;

    public SessionManager(JavaPlugin plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        registry.setRemovalHook(playerId -> {
            Consumer<UUID> hook = cacheEvictionHook;
            if (hook != null) hook.accept(playerId);
        });
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    public SessionRegistry registry() { return registry; }

    /**
     * Wire reconciler cache eviction (e.g. {@code cache::evictPlayer}): invoked
     * with the player UUID on every session removal (close/quit/disable).
     */
    public void setCacheEvictionHook(Consumer<UUID> hook) { this.cacheEvictionHook = hook; }

    /**
     * Register the initial-paint hook (QoL M2): invoked on the owner entity
     * thread immediately after every successful {@code completeOpen} while the
     * navigation token is still current. The hook performs the first-frame
     * paint for that token (integration/reconciler wiring: resolve the player
     * by {@code token.playerId()}, render, and apply via the revalidator).
     * Without a hook the open logs a WARNING and the session's owed-paint flag
     * stays set — fail-visible instead of a silently blank first frame.
     */
    public void setInitialPaintHook(Consumer<NavToken> hook) { this.initialPaintHook = hook; }

    public int sessionCount() { return registry.size(); }

    public Optional<GuiSession> find(UUID playerId) { return registry.find(playerId); }

    public GuiScreen currentScreen(UUID playerId) {
        GuiSession session = registry.get(playerId);
        return session == null ? null : session.current();
    }

    public boolean isCurrent(UUID playerId, NavToken token) {
        GuiSession session = registry.get(playerId);
        return session != null && session.isCurrent(token);
    }

    public boolean isCurrentScreen(UUID playerId, GuiScreen screen) {
        GuiSession session = registry.get(playerId);
        return session != null && session.isCurrentScreen(screen);
    }

    /**
     * Revalidator for reconciler flushes (contracts §2): a {@link BooleanSupplier}
     * sessions owns; the reconciler never reads GuiSession directly. Evaluated at
     * flush time: session present, token current, screen is current, player online,
     * open top holder ({@code getHolder(false)}) is this screen.
     */
    public BooleanSupplier revalidatorFor(UUID playerId, NavToken token, GuiScreen screen) {
        Objects.requireNonNull(playerId, "playerId");
        return () -> valid(playerId, token, screen);
    }

    /** Boolean form of {@link #revalidatorFor}. */
    public boolean valid(UUID playerId, NavToken token, GuiScreen screen) {
        GuiSession session = registry.get(playerId);
        if (session == null || !session.isCurrent(token) || screen != session.current()) return false;
        Player player = Bukkit.getPlayer(playerId);
        if (player == null || !player.isOnline()) return false;
        InventoryView open = player.getOpenInventory();
        return open != null && open.getTopInventory().getHolder(false) == screen;
    }

    /** Root open: navigate without pushing back-history, and clear any stale stack. */
    public NavToken openRoot(Player player, GuiScreen next) {
        NavToken token = navigate(player, next, null);
        if (token != null) registry.find(player.getUniqueId()).ifPresent(GuiSession::clearBackStack);
        return token;
    }

    /**
     * Begin navigation to a freshly minted screen. Bumps generation immediately,
     * schedules the swap on the entity scheduler; returns the navigation token,
     * or null when rejected (disposed session, owner mismatch, scheduler retired).
     */
    public NavToken navigate(Player player, GuiScreen next, Supplier<GuiScreen> backFactory) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(next, "next");
        UUID playerId = player.getUniqueId();
        GuiSession session = registry.compute(playerId);
        GuiScreen predecessor = session.current();
        NavToken token;
        try {
            token = session.beginNavigate(next, backFactory);
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.WARNING,
                "GUI navigate rejected gui=" + next.screenId() + " player=" + player.getName(), ex);
            return null;
        }
        ScheduledTask task;
        try {
            task = player.getScheduler().run(plugin, scheduled -> {
                GuiSession live = registry.get(playerId); // re-fetch: never capture the session
                if (live == null || live.isDisposed()) return;
                if (live.pendingGeneration() != token.generation() || live.current() != predecessor
                    || live.pendingScreen() != next) return; // superseded or ESC'd during deferral
                live.setTransitioning(true);
                InventoryView view = null;
                try {
                    view = player.openInventory(next.getInventory());
                } catch (RuntimeException ex) {
                    plugin.getLogger().log(Level.WARNING,
                        "GUI openInventory failed gui=" + next.screenId() + " player=" + player.getName(), ex);
                } finally {
                    live.setTransitioning(false);
                }
                if (view == null) {
                    if (registry.disposeIfCurrent(token, LifecycleReason.OPEN_CANCELLED))
                        plugin.getLogger().warning("GUI open cancelled; session disposed fail-closed gui="
                            + next.screenId() + " player=" + player.getName());
                    return;
                }
                if (live.completeOpen(token)) invokeInitialPaint(playerId, token, next);
            }, () -> registry.disposeIfCurrent(token, LifecycleReason.ENTITY_RETIRED));
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.WARNING,
                "GUI navigate scheduling failed gui=" + next.screenId() + " player=" + player.getName(), ex);
            registry.disposeIfCurrent(token, LifecycleReason.SCHEDULE_FAILED);
            return null;
        }
        if (task == null) { // already retired: neither callback will ever run (F7/R1 leak guard)
            plugin.getLogger().warning("GUI navigate scheduler retired at schedule time gui="
                + next.screenId() + " player=" + player.getName());
            registry.disposeIfCurrent(token, LifecycleReason.ENTITY_RETIRED);
            return null;
        }
        return token;
    }

    /**
     * M2 production paint step: run the registered initial-paint hook for a
     * just-opened navigation (same entity task, right after completeOpen) and
     * clear the owed flag only after the painter returns normally. A throwing
     * painter is logged SEVERE and the paint stays owed for the next flush;
     * renderer fail-close remains the reconciler's decision (ADR A17).
     */
    private void invokeInitialPaint(UUID playerId, NavToken token, GuiScreen screen) {
        GuiSession live = registry.get(playerId); // re-fetch, never capture the session
        if (live == null || !live.initialPaintOwed(token)) return;
        Consumer<NavToken> hook = initialPaintHook;
        if (hook == null) {
            plugin.getLogger().warning("GUI opened with no initial-paint hook registered gui="
                + screen.screenId() + " player=" + playerId
                + "; first frame stays blank until a flush paints it (setInitialPaintHook)");
            return;
        }
        try {
            hook.accept(token);
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.SEVERE,
                "GUI initial paint failed gui=" + screen.screenId() + " player=" + playerId, ex);
            return;
        }
        live.markInitialPainted(token);
    }

    /** Back navigation: pop a factory and navigate to its fresh screen. False when no history. */
    public boolean back(Player player) {
        Objects.requireNonNull(player, "player");
        GuiSession session = registry.get(player.getUniqueId());
        if (session == null) return false;
        Supplier<GuiScreen> factory = session.popBack();
        if (factory == null) return false;
        GuiScreen next;
        try {
            next = factory.get();
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.WARNING, "GUI back factory failed player=" + player.getName(), ex);
            return false;
        }
        if (next == null) return false;
        return navigate(player, next, null) != null;
    }

    /**
     * Token-checked deferred close: a queued close for screen A must never close
     * its replacement B (R2). The resulting close event disposes via handleClose.
     */
    public boolean closeNow(Player player, NavToken token) {
        if (player == null || token == null || !player.isOnline()) return false;
        try {
            ScheduledTask task = player.getScheduler().run(plugin, scheduled -> {
                if (player.isOnline() && isCurrent(player.getUniqueId(), token)) player.closeInventory();
            }, () -> registry.disposeIfCurrent(token, LifecycleReason.ENTITY_RETIRED));
            if (task == null) { // retired at schedule time: neither callback will run (R1)
                registry.disposeIfCurrent(token, LifecycleReason.ENTITY_RETIRED);
                return false;
            }
            return true;
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.WARNING, "GUI closeNow scheduling failed player=" + player.getName(), ex);
            return false;
        }
    }

    /** Deferred close for whatever screen is current now. */
    public boolean closeCurrent(Player player) {
        if (player == null) return false;
        GuiSession session = registry.get(player.getUniqueId());
        if (session == null) return false;
        return session.token().map(token -> closeNow(player, token)).orElse(false);
    }

    /**
     * Schedule a coalesced entity-thread action (store/reconciler flush seam).
     * At most one pending flush task per session; stale tokens drop silently.
     */
    public boolean scheduleFlush(UUID playerId, NavToken token, Runnable action) {
        Objects.requireNonNull(action, "action");
        GuiSession session = registry.get(playerId);
        if (session == null || !session.isCurrent(token)) return false;
        Player player = Bukkit.getPlayer(playerId);
        if (player == null || !player.isOnline()) return false;
        if (!session.tryMarkFlushScheduled()) return true; // already pending: coalesced
        ScheduledTask task;
        try {
            task = player.getScheduler().run(plugin, scheduled -> {
                session.clearFlushScheduled();
                if (isCurrent(playerId, token)) action.run();
            }, () -> {
                session.clearFlushScheduled();
                registry.disposeIfCurrent(token, LifecycleReason.ENTITY_RETIRED);
            });
        } catch (RuntimeException ex) {
            session.clearFlushScheduled();
            plugin.getLogger().log(Level.WARNING, "GUI flush scheduling failed player=" + playerId, ex);
            return false;
        }
        if (task == null) {
            session.clearFlushScheduled();
            registry.disposeIfCurrent(token, LifecycleReason.ENTITY_RETIRED);
            return false;
        }
        return true;
    }

    /** Close handling entry (MONITOR). Reason is telemetry only — never branched on. */
    public void handleClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        Object holder = event.getView().getTopInventory().getHolder(false);
        if (!(holder instanceof GuiScreen screen)) return;
        CloseOutcome outcome = registry.applyClose(screen);
        plugin.getLogger().log(Level.FINE, "GUI close outcome={0} gui={1} player={2} gen={3} eventReason={4}",
            new Object[]{outcome, screen.screenId(), player.getName(), screen.generation(), event.getReason()});
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) { handleClose(event); }

    /** Quit: unconditional purge (retires the screen, R7). */
    public void handleQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        if (registry.purge(playerId, LifecycleReason.QUIT))
            plugin.getLogger().log(Level.FINE, "GUI session purged on quit player={0}", playerId);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) { handleQuit(event); }

    /**
     * Per-session entity ticker (R5): replaces global scan loops. Delay/period
     * clamped to &gt;= 1 tick (EntityScheduler contract); tick revalidates the
     * token before running; a retired scheduler disposes if still current; the
     * task handle is installed as the session ticker so dispose/quit/disable
     * cancels it.
     */
    public boolean startTicker(UUID playerId, NavToken token, long delayTicks, long periodTicks, Runnable tick) {
        Objects.requireNonNull(tick, "tick");
        GuiSession session = registry.get(playerId);
        if (session == null || !session.isCurrent(token)) return false;
        Player player = Bukkit.getPlayer(playerId);
        if (player == null || !player.isOnline()) return false;
        ScheduledTask task;
        try {
            task = player.getScheduler().runAtFixedRate(plugin, scheduled -> {
                if (isCurrent(playerId, token)) tick.run();
            }, () -> registry.disposeIfCurrent(token, LifecycleReason.ENTITY_RETIRED),
                Math.max(1L, delayTicks), Math.max(1L, periodTicks));
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.WARNING, "GUI ticker scheduling failed player=" + playerId, ex);
            registry.disposeIfCurrent(token, LifecycleReason.SCHEDULE_FAILED);
            return false;
        }
        if (task == null) {
            registry.disposeIfCurrent(token, LifecycleReason.ENTITY_RETIRED);
            return false;
        }
        session.setTickerCancel(() -> task.cancel());
        return true;
    }

    /** Teleport entry (D4): location-bound screens dispose; others survive (no close fires on 26.3). */
    public void handleTeleport(PlayerTeleportEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        if (registry.applyTeleport(playerId))
            plugin.getLogger().log(Level.FINE, "GUI session disposed on teleport (location-bound) player={0}", playerId);
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent event) { handleTeleport(event); }

    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        if (event.getPlugin().equals(plugin)) shutdown();
    }

    /**
     * Disable shutdown: bump/dispose every generation first (all late callbacks
     * fail isCurrent), close holder screens with PLUGIN, leave zero sessions.
     */
    public void shutdown() {
        int before = registry.size();
        int disposed = registry.shutdownAll(LifecycleReason.DISABLE);
        for (Player player : Bukkit.getOnlinePlayers()) {
            try {
                if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof GuiScreen)
                    player.closeInventory(InventoryCloseEvent.Reason.PLUGIN);
            } catch (RuntimeException ex) {
                plugin.getLogger().log(Level.WARNING, "GUI disable close failed player=" + player.getName(), ex);
            }
        }
        plugin.getLogger().info("GUI sessions closed on disable: " + disposed
            + " (before=" + before + ", remaining=" + registry.size() + ")");
    }
}

package dev.reactgui.store;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Production {@link TickScheduler} backed by the Paper entity scheduler
 * (contracts/api-v1 §8): tasks run on the thread owning the entity,
 * &ge;1 tick out, and the {@code retired} callback fires instead of the task
 * if the entity is removed first. On non-Folia Paper the entity scheduler
 * collapses to the main thread, so this adapter is correct on both.
 *
 * <p>{@link #isOwnerThread()} is true inside adapter-run tasks (tracked with
 * a ThreadLocal) or when {@link Bukkit#isOwnedByCurrentRegion(Entity)}
 * reports this thread owns the entity (e.g. click handlers).
 *
 * <p>Retired handling: the platform guarantees task XOR retired. When
 * {@code EntityScheduler.run} returns null (entity already retired at
 * schedule time) the platform schedules nothing, so this adapter fires the
 * retired callback itself — guarded by an AtomicBoolean so it can never run
 * twice. That inline invocation happens on the scheduling thread; retired
 * callbacks must be cheap flag work only (see {@link TickScheduler}).
 */
public final class PaperEntityTickScheduler implements TickScheduler {

    private final Plugin plugin;
    private final Entity entity;
    private final ThreadLocal<Boolean> inTask = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public PaperEntityTickScheduler(Plugin plugin, Entity entity) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.entity = Objects.requireNonNull(entity, "entity");
    }

    public static PaperEntityTickScheduler forPlayer(Plugin plugin, Player player) {
        return new PaperEntityTickScheduler(plugin, player);
    }

    @Override
    public Handle schedule(Runnable task, Runnable retired) {
        Objects.requireNonNull(task, "task");
        AtomicBoolean retiredFired = new AtomicBoolean();
        Runnable retiredOnce = retired == null ? null : () -> {
            if (retiredFired.compareAndSet(false, true)) runWrapped(retired);
        };
        var scheduled = entity.getScheduler().run(plugin, t -> runWrapped(task), retiredOnce);
        if (scheduled == null) {
            if (retiredOnce != null) retiredOnce.run();
            return () -> { };
        }
        return scheduled::cancel;
    }

    @Override
    public Handle scheduleDelayed(Runnable task, Runnable retired, long delayMillis) {
        Objects.requireNonNull(task, "task");
        long ticks = Math.max(1L, (delayMillis + 49L) / 50L); // entity scheduler requires >= 1 tick
        AtomicBoolean retiredFired = new AtomicBoolean();
        Runnable retiredOnce = retired == null ? null : () -> {
            if (retiredFired.compareAndSet(false, true)) runWrapped(retired);
        };
        var scheduled = entity.getScheduler().runDelayed(plugin, t -> runWrapped(task), retiredOnce, ticks);
        if (scheduled == null) {
            if (retiredOnce != null) retiredOnce.run();
            return () -> { };
        }
        return scheduled::cancel;
    }

    @Override
    public boolean isOwnerThread() {
        return Boolean.TRUE.equals(inTask.get()) || Bukkit.isOwnedByCurrentRegion(entity);
    }

    private void runWrapped(Runnable task) {
        inTask.set(Boolean.TRUE);
        try {
            task.run();
        } finally {
            inTask.remove();
        }
    }
}

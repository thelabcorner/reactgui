package dev.reactgui;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Slot -> behaviour binding, diffed alongside specs in the same commit (S2).
 * THE single binding type (ADR-0002 unification — the former event-lane
 * {@code SlotBinding} is deleted; pass-through fields live here now).
 * Default accepts is {LEFT} only (ADR A3 — shift over top/bottom is a dupe vector);
 * RIGHT/SHIFT_* require an explicit opt-in via {@link #accepting}.
 *
 * <p>Pass-through (item-input) bindings are the ONLY bindings that may un-cancel a
 * top click, and only when {@link #acceptsIncoming(ItemStack)} accepts the resolved
 * incoming stack; they carry no handler (null) and dispatch never fires for them.
 * Predicate note for the reconciler diff: record equality includes the acceptor, so
 * screens should reuse a stable acceptor instance/field rather than a fresh lambda
 * per render (identity churn would surface as spurious action-change patches).
 */
public record Binding(
        ItemKind kind,
        Set<ClickType> accepts,
        Consumer<ClickCtx> handler,
        ItemKind.SoundSpec sound,
        long cooldownMillis,
        boolean passThrough,
        Predicate<ItemStack> incomingAcceptor) {

    public Binding {
        Objects.requireNonNull(kind, "kind");
        if (passThrough == (handler != null)) {
            throw new IllegalArgumentException("handler must be null iff passThrough (a null handler can never silently mean a dead button)");
        }
        if (accepts == null || accepts.isEmpty()) {
            accepts = kind.interactive ? Set.of(ClickType.LEFT) : Set.of();
        } else {
            accepts = Set.copyOf(accepts);
        }
        if (cooldownMillis <= 0) cooldownMillis = kind.cooldownMillis;
    }

    /** Compatibility constructor (pre-pass-through shape): a normal dispatch binding. */
    public Binding(ItemKind kind, Set<ClickType> accepts, Consumer<ClickCtx> handler,
                   ItemKind.SoundSpec sound, long cooldownMillis) {
        this(kind, accepts, handler, sound, cooldownMillis, false, null);
    }

    public static Binding of(ItemKind kind, Consumer<ClickCtx> handler) {
        return new Binding(kind, null, handler, null, 0, false, null);
    }

    public static Binding accepting(ItemKind kind, Consumer<ClickCtx> handler, ClickType first, ClickType... more) {
        EnumSet<ClickType> set = EnumSet.of(first, more);
        return new Binding(kind, set, handler, null, 0, false, null);
    }

    /** Item-input (pass-through) slot: un-cancels only clicks whose resolved incoming stack is accepted. */
    public static Binding passThrough(Predicate<ItemStack> incomingAcceptor) {
        return new Binding(ItemKind.BUTTON, null, null, null, 0, true, incomingAcceptor);
    }

    /** Copy with a different cooldown (values <= 0 fall back to the kind default at construction). */
    public Binding withCooldown(long millis) {
        return new Binding(kind, accepts, handler, sound, millis, passThrough, incomingAcceptor);
    }

    /** Copy accepting a different click-type allow-list. */
    public Binding withAccepts(Set<ClickType> newAccepts) {
        return new Binding(kind, newAccepts, handler, sound, cooldownMillis, passThrough, incomingAcceptor);
    }

    /** Whether a resolved incoming stack may enter this (pass-through) slot. Null/empty incoming never accepted; any stack error fails closed. */
    public boolean acceptsIncoming(ItemStack incoming) {
        try {
            return incoming != null && incoming.getType() != null && !incoming.getType().isAir()
                    && (incomingAcceptor == null || incomingAcceptor.test(incoming));
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** Effective sound: explicit override wins, else the kind default (null = silent). */
    public ItemKind.SoundSpec sound() {
        return sound != null ? sound : kind.defaultSound;
    }

    public boolean accepts(ClickType type) {
        return kind.interactive && accepts.contains(type);
    }
}

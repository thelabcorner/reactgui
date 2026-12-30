package dev.reactgui.sync.binding;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * T2 — 1:N Identical broadcast (contracts/api-v1 §3, ADR A11: deliberately rare).
 *
 * <p>Semantics implemented here: ONE projection derived from the snapshot is
 * applied, by reference, to every live viewer in the same tick-batch — the
 * binding-layer guarantee behind Bukkit's single shared {@code Inventory}
 * opened for all viewers.
 *
 * <p>Explicitly scoped (not in this headless slice): the Bukkit wiring — creating
 * the shared holder inventory, opening it per viewer, and deriving membership
 * from {@code inventory.getViewers()} — belongs to the sessions/items lanes'
 * production adapter, which feeds this binding's {@link ViewerSource} and
 * {@link ProjectionSink}. Constraints the adapter must honour (ADR A11): only
 * byte-identical containers, no derivation/privacy/localization, and
 * {@code Inventory.close()} kills all viewers. Until that adapter lands, T2 is
 * exercised at projection level only (identity test).
 */
public final class IdenticalBroadcast<S, D> extends ProjectionBinding<S, D> {

    public IdenticalBroadcast(ModelSource<S> source, String topic,
                              Function<S, D> projector, ProjectionSink<D> sink, ViewerSource viewers) {
        super(source, memoizing(projector), sink, viewers, topic, 0);
    }

    /**
     * Memoizes by snapshot identity: within a flush every viewer derives from the
     * SAME captured snapshot instance, so all receive the SAME projection instance
     * (the identity test pins this with a deliberately fresh-object projector).
     */
    private static <S, D> Deriver<S, D> memoizing(Function<S, D> projector) {
        final class Cache {
            S snapshot;
            D value;
        }
        Cache cache = new Cache();
        return (viewer, snapshot) -> {
            synchronized (cache) {
                if (cache.snapshot == snapshot) {
                    return Optional.ofNullable(cache.value);
                }
                D value = projector.apply(snapshot);
                cache.snapshot = snapshot;
                cache.value = value;
                return Optional.ofNullable(value);
            }
        };
    }
}

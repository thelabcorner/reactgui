package dev.reactgui.sync.binding;

import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * T3 — 1:N Derived broadcast, the live-board default (contracts/api-v1 §3;
 * research/sync T3, ClubKenoX live board generalized).
 *
 * <p>One shared read model, N per-viewer replicas: every derivation receives the
 * SAME captured snapshot plus the viewer's own slice inputs (own spots, balance,
 * locale…), so privacy is structural — a viewer only ever receives its own
 * projection. Writes from viewers land in private slices of the model (bet own
 * ticket, cash out own bet); that is disjoint-slice writing, not full M:N (T4).
 *
 * <p>Propagation is event-based with tick-batch coalescing (see
 * {@link ProjectionBinding}): a burst of commits produces one apply per live
 * viewer per flush, at the latest revision. Late joiners get the current
 * snapshot once — never a backlog replay.
 */
public final class DerivedBroadcast<S, D> extends ProjectionBinding<S, D> {

    public DerivedBroadcast(ModelSource<S> source, String topic,
                            BiFunction<UUID, S, D> deriver, ProjectionSink<D> sink, ViewerSource viewers) {
        super(source,
                (viewer, snapshot) -> Optional.ofNullable(deriver.apply(viewer, snapshot)),
                sink, viewers, topic, 0);
    }
}

package dev.reactgui.sync.binding;

import java.util.Optional;
import java.util.UUID;

/**
 * T5 — Interest-scoped binding (contracts/api-v1 §3; research/sync §2).
 *
 * <p>Interest = session + topic subscription: a viewer's deriver may return
 * {@link Optional#empty()} when the snapshot slice doesn't concern them — the
 * binding then advances their applied revision WITHOUT applying (no delta is
 * owed for a slice they never had), while committed state is never dropped
 * silently for interested viewers. Join is snapshot@revision; if a viewer's
 * applied revision lags by more than {@code gapWindow} at flush time the apply
 * is counted as a resync ({@link #resyncCount(UUID)}) — in this snapshot-deriving
 * engine every apply is already a full render, so resync is exact, not lossy.
 *
 * <p>Dynamic collections use {@link DynamicListBinding} (keyset paging + stable-key
 * patching) as the projection for a list-shaped interest.
 */
public final class InterestBinding<S, D> extends ProjectionBinding<S, D> {

    public InterestBinding(ModelSource<S> source, String topic,
                           Deriver<S, D> deriver, ProjectionSink<D> sink, ViewerSource viewers,
                           long gapWindow) {
        super(source, deriver, sink, viewers, topic, gapWindow);
    }
}

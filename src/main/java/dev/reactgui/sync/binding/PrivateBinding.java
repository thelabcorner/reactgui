package dev.reactgui.sync.binding;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * T1 — 1:1 Private binding (contracts/api-v1 §3, default topology).
 * One fixed owner viewer; model commits render only to that owner. Snapshot-props
 * 1:1 screens subscribe to nothing shared — they use this with a private source.
 */
public final class PrivateBinding<S, D> extends ProjectionBinding<S, D> {

    private final UUID owner;

    public PrivateBinding(ModelSource<S> source, UUID owner,
                          BiFunction<UUID, S, D> deriver, ProjectionSink<D> sink) {
        super(source,
                (viewer, snapshot) -> Optional.ofNullable(deriver.apply(viewer, snapshot)),
                sink,
                topic -> Set.of(owner),
                "private:" + owner,
                0);
        this.owner = owner;
        join(owner);
    }

    public UUID owner() {
        return owner;
    }

    @Override
    protected void validateJoin(UUID viewer) {
        if (!owner.equals(viewer)) {
            throw new IllegalArgumentException(
                    "T1 private binding admits only its owner " + owner + ", got " + viewer);
        }
    }
}

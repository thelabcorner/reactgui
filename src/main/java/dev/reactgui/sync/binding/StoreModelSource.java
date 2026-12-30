package dev.reactgui.sync.binding;

import dev.reactgui.store.Equality;
import dev.reactgui.store.ObservableStore;
import dev.reactgui.store.Subscription;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Thin adapter from the store lane's {@code dev.reactgui.store.ObservableStore<S>}
 * (contracts/api-v1 §1) to the binding layer's {@link ModelSource} port.
 *
 * <p>Uses a marking subscription with the identity selector and value equality,
 * so the callback fires once per commit that changes the snapshot (the store's
 * identical-reference publish bailout means no commit ⇒ no callback), and once
 * at subscribe time per store semantics. Bindings only mark viewers dirty from
 * the callback; rendering stays on the flush/entity thread (§8).
 */
public final class StoreModelSource<S> implements ModelSource<S> {

    private final ObservableStore<S> store;

    public StoreModelSource(ObservableStore<S> store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public ObservableStore<S> store() {
        return store;
    }

    @Override
    public S snapshot() {
        return store.snapshot();
    }

    @Override
    public long revision() {
        return store.revision();
    }

    @Override
    public AutoCloseable subscribe(Consumer<Long> onCommit) {
        Subscription<S, S> sub = store.subscribe(
                snapshot -> snapshot,
                Equality.valueEquality(),
                () -> onCommit.accept(store.revision()));
        return sub::close;
    }
}

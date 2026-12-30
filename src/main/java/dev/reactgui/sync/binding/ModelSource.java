package dev.reactgui.sync.binding;

import java.util.function.Consumer;

/**
 * Minimal port over the store lane's {@code dev.reactgui.store.ObservableStore<S>}
 * (contracts/api-v1 §1), so topology bindings compile and test standalone.
 *
 * <p>Adapter mapping (thin rename, owned by the store/sessions wiring):
 * {@code subscribe(sel, eq, onDirty)} with the identity selector and
 * {@code Objects.equals} equality maps to {@link #subscribe(Consumer)} where the
 * callback receives the store revision after each commit. {@link #snapshot()} and
 * {@link #revision()} delegate directly. Publishing is the aggregate owner's job;
 * bindings never publish (rollback ⇒ no publish ⇒ no invalidation, §1 fail-closed).
 *
 * <p>Threading: {@link #subscribe} callbacks may fire on any thread (typically the
 * store's single-writer worker). Implementations of the callback must only mark
 * state dirty — never touch Player/Inventory (contracts §8).
 */
public interface ModelSource<S> {

    /** Current immutable snapshot. Referentially stable between commits. */
    S snapshot();

    /** Monotonic commit revision (+1 per commit). */
    long revision();

    /**
     * Registers a commit listener receiving the new revision after each commit.
     * Returns a handle whose {@code close()} unsubscribes.
     */
    AutoCloseable subscribe(Consumer<Long> onCommit);
}

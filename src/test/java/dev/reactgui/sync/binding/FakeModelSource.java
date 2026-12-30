package dev.reactgui.sync.binding;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Test fake for {@link ModelSource}: atomic snapshot swap + monotonic revision + commit listeners. */
final class FakeModelSource<S> implements ModelSource<S> {
    private volatile S snapshot;
    private final AtomicLong revision = new AtomicLong();
    private final List<Consumer<Long>> listeners = new CopyOnWriteArrayList<>();

    FakeModelSource(S initial) {
        this.snapshot = initial;
    }

    long publish(S next) {
        snapshot = next;
        long rev = revision.incrementAndGet();
        listeners.forEach(l -> l.accept(rev));
        return rev;
    }

    @Override
    public S snapshot() {
        return snapshot;
    }

    @Override
    public long revision() {
        return revision.get();
    }

    @Override
    public AutoCloseable subscribe(Consumer<Long> onCommit) {
        listeners.add(onCommit);
        return () -> listeners.remove(onCommit);
    }
}

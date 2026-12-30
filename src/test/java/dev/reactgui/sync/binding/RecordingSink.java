package dev.reactgui.sync.binding;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Test fake {@link ProjectionSink} recording every apply per viewer in order. */
final class RecordingSink<D> implements ProjectionSink<D> {
    record Applied<D>(D value, long revision) {
    }

    private final Map<UUID, List<Applied<D>>> byViewer = new ConcurrentHashMap<>();

    @Override
    public void apply(UUID viewer, D projection, long revision) {
        byViewer.computeIfAbsent(viewer, k -> new ArrayList<>()).add(new Applied<>(projection, revision));
    }

    List<Applied<D>> of(UUID viewer) {
        return byViewer.getOrDefault(viewer, List.of());
    }

    int count(UUID viewer) {
        return of(viewer).size();
    }

    D last(UUID viewer) {
        List<Applied<D>> list = of(viewer);
        return list.isEmpty() ? null : list.get(list.size() - 1).value();
    }

    long lastRevision(UUID viewer) {
        List<Applied<D>> list = of(viewer);
        return list.isEmpty() ? -1 : list.get(list.size() - 1).revision();
    }
}

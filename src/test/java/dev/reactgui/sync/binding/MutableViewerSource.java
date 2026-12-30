package dev.reactgui.sync.binding;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Test fake for {@link ViewerSource}: mutable topic rosters, derived per call (never cached by bindings). */
final class MutableViewerSource implements ViewerSource {
    private final Map<String, Set<UUID>> byTopic = new HashMap<>();

    void set(String topic, Set<UUID> viewers) {
        byTopic.put(topic, Set.copyOf(viewers));
    }

    @Override
    public Set<UUID> liveViewers(String topic) {
        return byTopic.getOrDefault(topic, Set.of());
    }
}

package dev.reactgui.sync.binding;

import java.util.Set;
import java.util.UUID;

/**
 * Roster derivation port (contracts/api-v1 §3 registry invariant).
 *
 * <p>The single viewer registry is the sessions lane's
 * {@code Map<UUID,GuiSession>}; every roster this binding layer sees is DERIVED
 * by filtering that map (e.g. sessions' {@code derivedViewersWhere(screen ->
 * screen.topic().equals(topic))}). Bindings never maintain a parallel viewer
 * set of their own — the ClubKenoX parallel-{@code liveViewers} freeze (a stale
 * close deregistering a successor screen) is the exact failure this forbids.
 *
 * <p>For T2 (identical shared-instance) the production adapter derives the set
 * from the shared inventory's {@code getViewers()} instead — still derived,
 * never mirrored.
 */
@FunctionalInterface
public interface ViewerSource {

    /** Live viewer ids for {@code topic}, derived from the session registry at call time. */
    Set<UUID> liveViewers(String topic);
}

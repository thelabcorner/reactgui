package dev.reactgui.sync.binding;

import dev.reactgui.gui.GuiScreen;
import dev.reactgui.gui.GuiSession;
import dev.reactgui.gui.SessionRegistry;
import dev.reactgui.gui.ViewKey;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * {@link ViewerSource} adapter over the sessions lane's real
 * {@code dev.reactgui.gui.SessionRegistry} (contracts/api-v1 §3/§4).
 *
 * <p>Roster is DERIVED on every call via
 * {@link SessionRegistry#derivedViewersWhere(Predicate)} — this adapter keeps
 * no membership state of its own, so the ClubKenoX parallel-set freeze (I4)
 * cannot recur: a viewer whose current screen no longer matches simply stops
 * being derived, and {@link ProjectionBinding#syncMembership()} drops it.
 *
 * <p>Topic mapping: callers pass the binding topic as the {@code liveViewers}
 * argument; the conventional wiring matches it against the current screen's
 * id, e.g. {@code new SessionViewerSource(registry, s -> "live".equals(s.screenId()))}
 * with binding topic {@code "live"}. A custom predicate variant is available
 * for class-based screen discrimination.
 */
public final class SessionViewerSource implements ViewerSource {

    private final SessionRegistry registry;
    private final Predicate<? super GuiScreen> screenType; // non-null in predicate mode
    private final boolean byScreenId;

    public SessionViewerSource(SessionRegistry registry, Predicate<? super GuiScreen> screenType) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.screenType = Objects.requireNonNull(screenType, "screenType");
        this.byScreenId = false;
    }

    private SessionViewerSource(SessionRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.screenType = null;
        this.byScreenId = true;
    }

    /** Topic = screen id: {@code liveViewers(topic)} derives viewers whose current screen has that id. */
    public static SessionViewerSource byScreenId(SessionRegistry registry) {
        return new SessionViewerSource(registry);
    }

    @Override
    public Set<UUID> liveViewers(String topic) {
        if (byScreenId) {
            return Set.copyOf(registry.derivedViewersWhere(s -> topic.equals(s.screenId())));
        }
        return Set.copyOf(registry.derivedViewersWhere(screenType));
    }

    /** Committed-view identity for a viewer's current screen (reconciler {@link ViewKey} seam). */
    public Optional<ViewKey> viewKeyOf(UUID viewer) {
        GuiSession session = registry.get(Objects.requireNonNull(viewer, "viewer"));
        if (session == null || session.isDisposed()) {
            return Optional.empty();
        }
        GuiScreen current = session.current();
        if (current == null) {
            return Optional.empty();
        }
        return Optional.of(new ViewKey(viewer, current.generation(), current.screenId()));
    }

    /** Wiring helper: {@code viewer -> viewKeyOf(viewer)} for {@link RenderProjectionSink}. */
    public Function<UUID, ViewKey> viewKeys() {
        return viewer -> viewKeyOf(viewer)
                .orElseThrow(() -> new IllegalStateException("no live session/screen for viewer " + viewer));
    }

    /**
     * Flush revalidator for the reconciler seam: true iff the viewer's session
     * is live and its current screen is still generation-current at call time.
     * Resolves the session fresh on every call — never captures a stale screen.
     */
    public BooleanSupplier revalidatorOf(UUID viewer) {
        Objects.requireNonNull(viewer, "viewer");
        return () -> {
            GuiSession session = registry.get(viewer);
            return session != null && !session.isDisposed()
                    && session.current() != null && session.isCurrentScreen(session.current());
        };
    }

    /** Wiring helper: {@code viewer -> revalidatorOf(viewer)} for {@link RenderProjectionSink}. */
    public Function<UUID, BooleanSupplier> revalidators() {
        return this::revalidatorOf;
    }

    public SessionRegistry registry() {
        return registry;
    }
}

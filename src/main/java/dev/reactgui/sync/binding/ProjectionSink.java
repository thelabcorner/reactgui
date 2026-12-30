package dev.reactgui.sync.binding;

import java.util.UUID;

/**
 * Projection apply port (contracts/api-v1 §2/§8).
 *
 * <p>Production adapter: the reconciler lane commits a {@code RenderPlan}
 * (changed slots only, on the viewer's entity thread, never reopen-to-refresh).
 * This binding layer only derives projections and decides <em>when/who</em>;
 * it never touches an Inventory itself.
 *
 * <p>Threading: {@link #apply} must be called on the target viewer's entity
 * thread (or the Paper main thread). Bindings call it only from
 * {@link ProjectionBinding#flush()}, which the sessions lane schedules per
 * viewer via the entity scheduler.
 *
 * @param <D> projection type (in production: the render lane's RenderPlan)
 */
@FunctionalInterface
public interface ProjectionSink<D> {

    void apply(UUID viewer, D projection, long revision);
}

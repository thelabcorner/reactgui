/**
 * Topology bindings (contracts/api-v1 §3): T1 1:1 private, T2 1:N identical,
 * T3 1:N derived broadcast, T4 M:N synchronized ({@link SyncRoom}), T5
 * interest-scoped + dynamic lists ({@link InterestBinding},
 * {@link DynamicListBinding}). Event-based invalidation is the propagation
 * model throughout: commits mark dirty, {@link ProjectionBinding#flush()} is
 * the tick-batch — no polling, no reopen-per-tick.
 *
 * <p>Seams (thin adapters over the landed sibling-lane types):
 * <ul>
 *   <li>{@code dev.reactgui.store.ObservableStore} → {@link ModelSource}:
 *       {@link StoreModelSource} (identity selector + value equality, marking sub).</li>
 *   <li>{@code dev.reactgui.gui.SessionRegistry} → {@link ViewerSource}:
 *       {@link SessionViewerSource} (roster derived per call via
 *       {@code derivedViewersWhere}; topic = current screen id; also supplies
 *       reconciler {@code ViewKey}s + flush revalidators).</li>
 *   <li>{@code dev.reactgui.gui.TickBatcher}/{@code ViewPatchCache} →
 *       {@link ProjectionSink}: {@link RenderProjectionSink}
 *       ({@code RenderPlan} changed-slot commits; FAILED flush rethrows for
 *       binding-level isolation/retry, DROPPED_STALE recorded).</li>
 * </ul>
 * T2's Bukkit shared-{@code Inventory} wiring is scoped to the sessions/items
 * adapter (see {@link IdenticalBroadcast}); its projection semantics are
 * implemented and tested here.
 */
package dev.reactgui.sync.binding;

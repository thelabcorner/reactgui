package dev.reactgui.sync.binding;

import dev.reactgui.RenderPlan;
import dev.reactgui.gui.FlushResult;
import dev.reactgui.gui.SlotWriter;
import dev.reactgui.gui.TickBatcher;
import dev.reactgui.gui.ViewKey;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * {@link ProjectionSink} adapter over the reconciler lane's real
 * {@code dev.reactgui.gui.TickBatcher} + {@code ViewPatchCache}
 * (contracts/api-v1 §2/§3/§8): derived {@link RenderPlan}s are marked dirty and
 * flushed here, so changed-slot diffing, bailout metrics and baseline commits
 * are the reconciler's — this binding layer only decides when/who (it never
 * renders ItemStacks itself and never reopens).
 *
 * <p>Failure mapping: a reconciler {@code FAILED} flush (baseline NOT committed,
 * fail-closed per §2) is rethrown as {@link IllegalStateException} so
 * {@link ProjectionBinding#flush()} retains the viewer's dirty flag for retry
 * and surfaces it via {@code lastFailure}; the {@link FlushResult} remains
 * available via {@link #lastResult(UUID)} for the sessions lane's fail-close
 * decision (ADR A17). {@code DROPPED_STALE} is recorded and swallowed: the
 * viewer was superseded, and membership derivation on the next binding flush
 * drops/re-keys it — retrying would just re-drop.
 *
 * <p>Threading: {@link #apply} runs inside {@code ProjectionBinding.flush()},
 * i.e. on viewer entity threads in production. {@link #evict(UUID)} is the
 * terminal-dispose hook (wire it into the session registry removal seam).
 */
public final class RenderProjectionSink implements ProjectionSink<RenderPlan> {

    private final TickBatcher batcher;
    private final Function<UUID, ViewKey> keys;
    private final Function<UUID, SlotWriter> writers;
    private final Function<UUID, BooleanSupplier> revalidators; // nullable per viewer = always current
    private final Map<UUID, FlushResult> lastResults = new ConcurrentHashMap<>();

    public RenderProjectionSink(TickBatcher batcher,
                                Function<UUID, ViewKey> keys,
                                Function<UUID, SlotWriter> writers,
                                Function<UUID, BooleanSupplier> revalidators) {
        this.batcher = Objects.requireNonNull(batcher, "batcher");
        this.keys = Objects.requireNonNull(keys, "keys");
        this.writers = Objects.requireNonNull(writers, "writers");
        this.revalidators = revalidators;
    }

    @Override
    public void apply(UUID viewer, RenderPlan plan, long revision) {
        Objects.requireNonNull(viewer, "viewer");
        Objects.requireNonNull(plan, "plan");
        ViewKey key = Objects.requireNonNull(keys.apply(viewer), "no ViewKey for viewer " + viewer);
        SlotWriter writer = Objects.requireNonNull(writers.apply(viewer), "no SlotWriter for viewer " + viewer);
        BooleanSupplier revalidator = revalidators == null ? null : revalidators.apply(viewer);
        batcher.markDirty(key, () -> plan);
        FlushResult result = batcher.flush(key, writer, revalidator);
        lastResults.put(viewer, result);
        if (result.status() == FlushResult.Status.FAILED) {
            throw new IllegalStateException(
                    "render flush failed for viewer " + viewer + " at revision " + revision, result.error());
        }
    }

    public Optional<FlushResult> lastResult(UUID viewer) {
        return Optional.ofNullable(lastResults.get(viewer));
    }

    /** Terminal dispose: drops pending marks + committed baseline for the viewer. */
    public void evict(UUID viewer) {
        batcher.evictPlayer(viewer);
        lastResults.remove(viewer);
    }

    public TickBatcher batcher() {
        return batcher;
    }
}

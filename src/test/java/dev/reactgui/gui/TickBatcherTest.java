package dev.reactgui.gui;

import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Flush semantics (contracts/api-v1 §1/§2): unchanged slots produce ZERO
 * writer calls (acceptance criterion), bursts coalesce to one render,
 * A-&gt;B-&gt;A renders zero patches, stale revalidation drops silently.
 * The recording writer is the only write surface a flush can reach.
 */
class TickBatcherTest {

    static final class RecordingWriter implements SlotWriter {
        final Map<Integer, ItemStack> written = new HashMap<>();
        final List<Integer> writes = new ArrayList<>();

        @Override
        public void setItem(int slot, ItemStack stack) {
            writes.add(slot);
            if (stack == null) written.remove(slot);
            else written.put(slot, stack);
        }
    }

    private static TickBatcher batcher() {
        // Headless tokens: real ItemStack ctor needs a server RegistryAccess (see TestTokens).
        return new TickBatcher(new ViewPatchCache(), new TestTokens.CountingFactory().factory);
    }

    private static TickBatcher batcher(TestTokens.CountingFactory counting) {
        return new TickBatcher(new ViewPatchCache(), counting.factory);
    }

    private static SlotSpec spec(String key) {
        return new SlotSpec(key, Material.PAPER);
    }

    private static RenderPlan plan27(SlotSpec... placed) {
        // slots 0..26; placed[i] goes to slot i when non-null marker passed via helper below
        List<SlotSpec> slots = new ArrayList<>(Collections.nCopies(27, null));
        for (int i = 0; i < placed.length; i++) slots.set(i, placed[i]);
        return new RenderPlan(3, Component.text("T"), slots, Map.of());
    }

    private static ViewKey key(long generation) {
        return new ViewKey(UUID.fromString("00000000-0000-0000-0000-000000000001"), generation, "test.screen");
    }

    @Test
    void unchangedSlotsProduceZeroPatches() {
        TickBatcher batcher = batcher();
        RecordingWriter writer = new RecordingWriter();
        ViewKey key = key(1);
        RenderPlan plan = plan27(spec("a"), null, spec("c"));

        batcher.markDirty(key, () -> plan);
        FlushResult first = batcher.flush(key, writer, () -> true);
        assertEquals(FlushResult.Status.APPLIED, first.status());
        assertEquals(2, first.patchedSlots());
        assertEquals(List.of(0, 2), writer.writes);

        writer.writes.clear();
        batcher.markDirty(key, () -> plan27(spec("a"), null, spec("c"))); // equal fresh plan
        FlushResult second = batcher.flush(key, writer, () -> true);
        assertEquals(FlushResult.Status.APPLIED, second.status());
        assertEquals(0, second.patchedSlots(), "unchanged slots must produce zero patches");
        assertTrue(writer.writes.isEmpty(), "writer must not be called for unchanged slots");
        assertEquals(27, second.patch().compared());
        assertEquals(27, second.patch().skipped());
    }

    @Test
    void singleChangeWritesOnlyChangedSlot() {
        TestTokens.CountingFactory counting = new TestTokens.CountingFactory();
        TickBatcher batcher = batcher(counting);
        RecordingWriter writer = new RecordingWriter();
        ViewKey key = key(1);
        batcher.markDirty(key, () -> plan27(spec("a"), spec("b"), spec("c")));
        batcher.flush(key, writer, () -> true);
        writer.writes.clear();

        var changed = new SlotSpec("b", Material.EMERALD, 1, null, List.of(), true, null, false, java.util.Set.of(), dev.reactgui.ItemKind.INFO);
        batcher.markDirty(key, () -> plan27(spec("a"), changed, spec("c")));
        FlushResult result = batcher.flush(key, writer, () -> true);
        assertEquals(1, result.patchedSlots());
        assertEquals(List.of(1), writer.writes);
        assertEquals(Material.EMERALD, counting.specByToken.get(writer.written.get(1)).material());
    }

    @Test
    void clearWritesNullToSlot() {
        TickBatcher batcher = batcher();
        RecordingWriter writer = new RecordingWriter();
        ViewKey key = key(1);
        batcher.markDirty(key, () -> plan27(spec("a")));
        batcher.flush(key, writer, () -> true);
        writer.writes.clear();
        batcher.markDirty(key, () -> plan27((SlotSpec) null));
        FlushResult result = batcher.flush(key, writer, () -> true);
        assertEquals(1, result.patchedSlots());
        assertEquals(List.of(0), writer.writes);
        assertFalse(writer.written.containsKey(0));
    }

    @Test
    void burstMarksCoalesceToOneRenderOfLatest() {
        TickBatcher batcher = batcher();
        RecordingWriter writer = new RecordingWriter();
        ViewKey key = key(1);
        AtomicInteger renders = new AtomicInteger();
        for (int i = 0; i < 5; i++) {
            int v = i;
            batcher.markDirty(key, () -> {
                renders.incrementAndGet();
                return plan27(spec("v" + v));
            });
        }
        FlushResult result = batcher.flush(key, writer, () -> true);
        assertEquals(1, renders.get(), "burst between flushes must render at most once");
        assertEquals(1, result.patchedSlots());
        assertTrue(writer.written.containsKey(0));
        assertFalse(batcher.isDirty(key));
    }

    @Test
    void levelTriggeredABAProducesZeroPatches() {
        TickBatcher batcher = batcher();
        RecordingWriter writer = new RecordingWriter();
        ViewKey key = key(1);
        batcher.markDirty(key, () -> plan27(spec("A")));
        batcher.flush(key, writer, () -> true);
        writer.writes.clear();
        // State went A -> B -> A before the next flush: latest supplier is A again.
        batcher.markDirty(key, () -> plan27(spec("B")));
        batcher.markDirty(key, () -> plan27(spec("A")));
        FlushResult result = batcher.flush(key, writer, () -> true);
        assertEquals(0, result.patchedSlots());
        assertTrue(writer.writes.isEmpty());
    }

    @Test
    void staleRevalidationDropsFlushWithoutWritesOrCommit() {
        TickBatcher batcher = batcher();
        RecordingWriter writer = new RecordingWriter();
        ViewKey key = key(1);
        batcher.markDirty(key, () -> plan27(spec("A")));
        batcher.flush(key, writer, () -> true);
        writer.writes.clear();

        batcher.markDirty(key, () -> plan27(spec("B")));
        FlushResult dropped = batcher.flush(key, writer, () -> false);
        assertEquals(FlushResult.Status.DROPPED_STALE, dropped.status());
        assertTrue(writer.writes.isEmpty());
        assertTrue(batcher.isDirty(key),
                "hardening: stale flush must RETAIN the dirty mark (no lost update)");

        // Baseline still A: flushing B for real (no re-mark needed) patches exactly slot 0.
        FlushResult applied = batcher.flush(key, writer, () -> true);
        assertEquals(FlushResult.Status.APPLIED, applied.status());
        assertEquals(1, applied.patchedSlots());
        assertEquals(List.of(0), writer.writes);
        assertFalse(batcher.isDirty(key), "applied flush consumes its mark");
    }

    @Test
    void staleFlushRetainsMarkNoLostUpdateWithoutReMark() {
        // Acceptance: a flush dropping a stale render must not consume its
        // dirty mark — the next valid flush applies it with no new markDirty.
        TestTokens.CountingFactory counting = new TestTokens.CountingFactory();
        TickBatcher batcher = batcher(counting);
        RecordingWriter writer = new RecordingWriter();
        ViewKey key = key(1);
        batcher.markDirty(key, () -> plan27(spec("A")));
        batcher.flush(key, writer, () -> true);
        writer.writes.clear();
        counting.builtSpecs.clear();

        batcher.markDirty(key, () -> plan27(spec("B")));
        assertEquals(FlushResult.Status.DROPPED_STALE, batcher.flush(key, writer, () -> false).status());
        assertTrue(batcher.isDirty(key));
        assertTrue(writer.writes.isEmpty());
        assertTrue(counting.builtSpecs.isEmpty(), "stale flush must not even render");

        FlushResult applied = batcher.flush(key, writer, () -> true);
        assertEquals(FlushResult.Status.APPLIED, applied.status());
        assertEquals(List.of(0), writer.writes);
        assertEquals("B", counting.builtSpecs.get(0).key());
    }

    @Test
    void newerMarkLandingMidFlushIsNotEaten() {
        TestTokens.CountingFactory counting = new TestTokens.CountingFactory();
        TickBatcher batcher = batcher(counting);
        RecordingWriter writer = new RecordingWriter();
        ViewKey key = key(1);
        // Supplier for B re-marks C during render (concurrent publish landing mid-flush).
        batcher.markDirty(key, () -> {
            batcher.markDirty(key, () -> plan27(spec("C")));
            return plan27(spec("B"));
        });
        FlushResult first = batcher.flush(key, writer, () -> true);
        assertEquals(FlushResult.Status.APPLIED, first.status());
        assertTrue(batcher.isDirty(key), "newer mark C must survive B's flush");
        writer.writes.clear();
        counting.builtSpecs.clear();
        FlushResult second = batcher.flush(key, writer, () -> true);
        assertEquals(FlushResult.Status.APPLIED, second.status());
        assertEquals(List.of(0), writer.writes);
        assertEquals("C", counting.builtSpecs.get(0).key(), "second flush renders the newer mark, not a lost B");
        assertFalse(batcher.isDirty(key));
    }

    @Test
    void repeatedSupersededFlushesRetainMarkBoundedThenSingleApply() {
        // QoL M1 regression: dirty -> flush superseded (repeatedly) -> dirty
        // retained, latest paints exactly once when revalidator clears.
        // Bounded retry semantics: stale attempts never invoke the supplier,
        // never consume, and apply at most once; retention ends at apply or
        // sessions evictPlayer on dispose (no unbounded internal retry loop —
        // flush cadence is caller-driven via sessions.scheduleFlush).
        TickBatcher batcher = batcher();
        RecordingWriter writer = new RecordingWriter();
        ViewKey key = key(1);
        batcher.markDirty(key, () -> plan27(spec("A")));
        batcher.flush(key, writer, () -> true);
        writer.writes.clear();

        AtomicInteger supplierCalls = new AtomicInteger();
        batcher.markDirty(key, () -> {
            supplierCalls.incrementAndGet();
            return plan27(spec("B"));
        });
        for (int attempt = 0; attempt < 5; attempt++) {
            FlushResult dropped = batcher.flush(key, writer, () -> false);
            assertEquals(FlushResult.Status.DROPPED_STALE, dropped.status());
            assertTrue(batcher.isDirty(key), "attempt " + attempt + ": mark must survive superseded flush");
        }
        assertEquals(0, supplierCalls.get(), "stale flushes must never render");
        assertTrue(writer.writes.isEmpty());

        FlushResult applied = batcher.flush(key, writer, () -> true);
        assertEquals(FlushResult.Status.APPLIED, applied.status());
        assertEquals(List.of(0), writer.writes);
        assertEquals(1, supplierCalls.get(), "latest state paints exactly once");
        assertEquals(FlushResult.Status.NOOP, batcher.flush(key, writer, () -> true).status(),
                "no double-apply after the retained mark finally lands");
    }

    @Test
    void flushAllIsolatesFailuresPerSession() {
        TickBatcher batcher = batcher();
        RecordingWriter goodWriter = new RecordingWriter();
        RecordingWriter badWriter = new RecordingWriter();
        ViewKey good = new ViewKey(key(1).playerId(), 1, "good.screen");
        ViewKey bad = new ViewKey(key(1).playerId(), 1, "bad.screen");
        batcher.markDirty(good, () -> plan27(spec("G1")));
        batcher.markDirty(bad, () -> plan27(spec("B1")));
        batcher.flush(good, goodWriter, () -> true);
        batcher.flush(bad, badWriter, () -> true);

        batcher.markDirty(good, () -> plan27(spec("G2")));
        batcher.markDirty(bad, () -> { throw new IllegalStateException("render-boom"); });
        Map<ViewKey, RecordingWriter> writers = Map.of(good, goodWriter, bad, badWriter);
        var results = batcher.flushAll(writers::get, k -> () -> true);
        assertEquals(2, results.size());
        var byKey = new java.util.HashMap<ViewKey, FlushResult>();
        results.forEach(r -> byKey.put(r.key(), r));
        assertEquals(FlushResult.Status.APPLIED, byKey.get(good).status(), "good session unaffected by bad render");
        assertEquals(FlushResult.Status.FAILED, byKey.get(bad).status());
        assertEquals("render-boom", byKey.get(bad).error().getMessage());
        // Bad baseline untouched (still B1 committed): re-render B1 diffs to zero.
        batcher.markDirty(bad, () -> plan27(spec("B1")));
        assertEquals(0, batcher.flush(bad, badWriter, () -> true).patchedSlots());
        // Good baseline advanced to G2.
        batcher.markDirty(good, () -> plan27(spec("G2")));
        assertEquals(0, batcher.flush(good, goodWriter, () -> true).patchedSlots());
    }

    @Test
    void renderFailureFailsClosedWithoutCommit() {
        TickBatcher batcher = batcher();
        RecordingWriter writer = new RecordingWriter();
        ViewKey key = key(1);
        batcher.markDirty(key, () -> plan27(spec("A")));
        batcher.flush(key, writer, () -> true);
        writer.writes.clear();

        batcher.markDirty(key, () -> { throw new IllegalStateException("boom"); });
        FlushResult failed = batcher.flush(key, writer, () -> true);
        assertEquals(FlushResult.Status.FAILED, failed.status());
        assertTrue(writer.writes.isEmpty());
        assertEquals("boom", failed.error().getMessage());

        // Baseline untouched: same A plan still diffs to zero.
        batcher.markDirty(key, () -> plan27(spec("A")));
        assertEquals(0, batcher.flush(key, writer, () -> true).patchedSlots());
    }

    @Test
    void generationChangeUsesFreshBaseline() {
        TickBatcher batcher = batcher();
        RecordingWriter writer = new RecordingWriter();
        batcher.markDirty(key(1), () -> plan27(spec("A")));
        batcher.flush(key(1), writer, () -> true);
        writer.writes.clear();
        // Same content, new generation: fresh baseline = all-empty, so slot 0 patches once.
        batcher.markDirty(key(2), () -> plan27(spec("A")));
        FlushResult result = batcher.flush(key(2), writer, () -> true);
        assertEquals(1, result.patchedSlots());
        assertEquals(List.of(0), writer.writes);
    }

    @Test
    void flushWithNothingDirtyIsNoopAndFlushSyncSharesPath() {
        TickBatcher batcher = batcher();
        RecordingWriter writer = new RecordingWriter();
        assertEquals(FlushResult.Status.NOOP, batcher.flush(key(9), writer, () -> true).status());
        batcher.markDirty(key(9), () -> plan27(spec("x")));
        assertEquals(FlushResult.Status.APPLIED, batcher.flushSync(key(9), writer, () -> true).status());
        assertEquals(List.of(0), writer.writes);
    }

    @Test
    void evictPlayerDropsPendingAndBaseline() {
        TickBatcher batcher = batcher();
        ViewKey key = key(3);
        batcher.markDirty(key, () -> plan27(spec("A")));
        batcher.evictPlayer(key.playerId());
        assertFalse(batcher.isDirty(key));
        assertTrue(batcher.cache().committed(key).isEmpty());
    }
}

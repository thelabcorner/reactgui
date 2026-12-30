package dev.reactgui.sync.binding;

import dev.reactgui.ItemKind;
import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import dev.reactgui.Binding;
import dev.reactgui.gui.GuiScreen;
import dev.reactgui.gui.GuiSession;
import dev.reactgui.gui.ItemFactory;
import dev.reactgui.gui.NavToken;
import dev.reactgui.gui.SessionRegistry;
import dev.reactgui.gui.SlotWriter;
import dev.reactgui.gui.TickBatcher;
import dev.reactgui.gui.ViewPatchCache;
import dev.reactgui.store.InMemoryObservableStore;
import dev.reactgui.sync.ApplyResult;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Hardening pins on the LANDED real contract types (stage-2 sync hardening):
 * real {@code InMemoryObservableStore}, real {@code SessionRegistry}/
 * {@code GuiSession} derivation via {@link SessionViewerSource}, real
 * {@code RenderPlan}/{@code SlotSpec} through {@link RenderProjectionSink} →
 * {@code TickBatcher}/{@code ViewPatchCache}. Fakes live only at the edges:
 * the inventory {@link SlotWriter} (recording) and {@code GuiScreen} stubs
 * (null inventory, the sessions-lane headless pattern).
 */
class RealContractBindingTest {

    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID C = UUID.fromString("00000000-0000-0000-0000-00000000000c");

    // ---- edge fakes ---------------------------------------------------------

    /** Sessions-lane headless screen stub (pure tests never open an inventory). */
    static final class StubScreen implements GuiScreen {
        private final String id;
        private final UUID owner;
        private long generation;
        private boolean retired;

        StubScreen(String id, UUID owner) {
            this.id = id;
            this.owner = owner;
        }

        @Override public String screenId() { return id; }
        @Override public UUID ownerId() { return owner; }
        @Override public long generation() { return generation; }
        @Override public void stampGeneration(long generation) { this.generation = generation; }
        @Override public boolean retired() { return retired; }
        @Override public void retire() { retired = true; }
        @Override public Map<Integer, Binding> bindings() { return Map.of(); }
        @Override public Inventory getInventory() { return null; }
    }

    /** Recording inventory edge: the only write surface a flush can reach. */
    static final class RecordingWriter implements SlotWriter {
        final Map<Integer, ItemStack> slots = new HashMap<>();
        final List<Integer> writes = new ArrayList<>();

        @Override
        public void setItem(int slot, ItemStack stack) {
            writes.add(slot);
            if (stack == null) slots.remove(slot);
            else slots.put(slot, stack);
        }

        void clearWrites() {
            writes.clear();
        }
    }

    private static ItemStack token() {
        try {
            Field f = Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            return (ItemStack) ((Unsafe) f.get(null)).allocateInstance(ItemStack.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- board model/deriver on real RenderPlan/SlotSpec --------------------

    record BoardState(int drawNo, List<String> revealed, Map<UUID, Set<String>> own) {
        BoardState {
            revealed = List.copyOf(revealed);
            Map<UUID, Set<String>> copy = new HashMap<>();
            own.forEach((k, v) -> copy.put(k, Set.copyOf(v)));
            own = Map.copyOf(copy);
        }
    }

    private static BoardState board(int drawNo, List<String> revealed) {
        return new BoardState(drawNo, revealed, Map.of(
                A, Set.of("n1", "n3"),
                B, Set.of("n2"),
                C, Set.of("n2", "n5")));
    }

    private static SlotSpec spec(String key, Material material, int amount, String name) {
        return new SlotSpec(key, material, amount, Component.text(name), List.of(), null, null, false,
                SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
    }

    /** Per-viewer derivation: own revealed cells glint DIAMOND, others' EMERALD, unrevealed PAPER. */
    private static RenderPlan renderBoard(UUID viewer, BoardState s) {
        RenderPlan.Builder plan = RenderPlan.builder(1, Component.text("Live draw #" + s.drawNo()));
        plan.place(0, spec("header", Material.CLOCK, Math.max(1, s.revealed().size()),
                "revealed=" + s.revealed().size() + " draw=" + s.drawNo()));
        for (int n = 1; n <= 8; n++) {
            String label = "n" + n;
            boolean revealed = s.revealed().contains(label);
            boolean mine = s.own().getOrDefault(viewer, Set.of()).contains(label);
            Material material = !revealed ? Material.PAPER : mine ? Material.DIAMOND : Material.EMERALD;
            plan.place(n, new SlotSpec("cell:" + n, material, n, Component.text("" + n), List.of(),
                    (revealed && mine) ? Boolean.TRUE : null, null, false,
                    SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO));
        }
        return plan.build();
    }

    // ---- rig of real types ---------------------------------------------------

    static final class Rig {
        final SessionRegistry registry = new SessionRegistry();
        final InMemoryObservableStore<BoardState> store =
                new InMemoryObservableStore<>(board(1, List.of()));
        final StoreModelSource<BoardState> source = new StoreModelSource<>(store);
        final SessionViewerSource viewers = SessionViewerSource.byScreenId(registry);
        final Map<ItemStack, SlotSpec> specByToken = Collections.synchronizedMap(new IdentityHashMap<>());
        final ItemFactory factory = new ItemFactory(spec -> {
            ItemStack t = token();
            specByToken.put(t, spec);
            return t;
        }, stack -> stack);
        final TickBatcher batcher = new TickBatcher(new ViewPatchCache(), factory);
        final Map<UUID, RecordingWriter> writers = new HashMap<>();
        final RenderProjectionSink sink = new RenderProjectionSink(batcher, viewers.viewKeys(),
                v -> writers.computeIfAbsent(v, k -> new RecordingWriter()), viewers.revalidators());

        DerivedBroadcast<BoardState, RenderPlan> newBoardBinding() {
            return new DerivedBroadcast<>(source, "live", RealContractBindingTest::renderBoard, sink, viewers);
        }

        StubScreen open(UUID player, String screenId) {
            GuiSession session = registry.compute(player);
            StubScreen screen = new StubScreen(screenId, player);
            NavToken token = session.beginNavigate(screen, null);
            if (!session.completeOpen(token)) {
                throw new IllegalStateException("completeOpen failed for " + player + "/" + screenId);
            }
            return screen;
        }

        void publishRevealed(List<String> revealed) {
            store.publish(s -> board(s.drawNo(), revealed));
        }

        SlotSpec specAt(UUID viewer, int slot) {
            RecordingWriter w = writers.get(viewer);
            return w == null ? null : specByToken.get(w.slots.get(slot));
        }

        int writeCount(UUID viewer) {
            RecordingWriter w = writers.get(viewer);
            return w == null ? 0 : w.writes.size();
        }
    }

    @Test
    void t3SameTickBatchOnRealTypes() {
        Rig rig = new Rig();
        rig.open(A, "live");
        rig.open(B, "live");
        rig.open(C, "hub"); // not on the live topic: derived roster must exclude C
        DerivedBroadcast<BoardState, RenderPlan> binding = rig.newBoardBinding();

        ProjectionBinding.FlushReport first = binding.flush();
        assertEquals(2, first.applied());
        assertEquals(9, rig.writeCount(A), "initial render writes header + 8 cells");
        assertEquals(9, rig.writeCount(B));
        assertEquals(0, rig.writeCount(C), "hub viewer is not a live-topic subscriber");

        rig.writers.values().forEach(RecordingWriter::clearWrites);
        rig.publishRevealed(List.of("n1"));
        rig.publishRevealed(List.of("n1", "n2"));
        rig.publishRevealed(List.of("n1", "n2", "n3")); // burst: rev 0 -> 3, no flush between

        ProjectionBinding.FlushReport burst = binding.flush();
        assertEquals(2, burst.applied());
        assertEquals(0, burst.failed());
        assertEquals(3, rig.store.revision());
        // One coalesced apply per viewer at the latest revision: header + cells n1..n3 changed.
        assertEquals(Set.of(0, 1, 2, 3), new java.util.HashSet<>(rig.writers.get(A).writes));
        assertEquals(4, rig.sink.lastResult(A).orElseThrow().patchedSlots());
        assertEquals(4, rig.sink.lastResult(B).orElseThrow().patchedSlots());
        assertEquals(Material.DIAMOND, rig.specAt(A, 1).material(), "A owns n1");
        assertEquals(Material.EMERALD, rig.specAt(A, 2).material());
        assertEquals(Material.EMERALD, rig.specAt(B, 1).material());
        assertEquals(Material.DIAMOND, rig.specAt(B, 2).material(), "B owns n2");
        assertEquals(Material.PAPER, rig.specAt(A, 4).material(), "n4 not yet revealed");
        assertEquals(3, binding.appliedRevision(A));
        binding.close();
    }

    @Test
    void lateJoinerMidRevealRendersCurrentState() {
        Rig rig = new Rig();
        rig.open(A, "live");
        rig.open(B, "live");
        rig.open(C, "hub");
        DerivedBroadcast<BoardState, RenderPlan> binding = rig.newBoardBinding();
        binding.flush();

        for (int n = 1; n <= 5; n++) {
            List<String> revealed = new ArrayList<>();
            for (int i = 1; i <= n; i++) {
                revealed.add("n" + i);
            }
            rig.publishRevealed(revealed);
            binding.flush(); // A/B track the reveal each step
        }
        assertEquals(5, rig.store.revision());
        int aWritesBefore = rig.writeCount(A);

        rig.open(C, "live"); // C joins mid-reveal (5 of 8 cells revealed)

        ProjectionBinding.FlushReport joinFlush = binding.flush();
        assertEquals(1, joinFlush.applied(), "only the late joiner renders in this batch");
        assertEquals(9, rig.writeCount(C), "late joiner gets one full current-state render");
        assertEquals(9, rig.sink.lastResult(C).orElseThrow().patchedSlots());
        assertEquals(Material.EMERALD, rig.specAt(C, 1).material(), "n1 revealed, not C's");
        assertEquals(Material.DIAMOND, rig.specAt(C, 2).material(), "C owns n2");
        assertEquals(Material.DIAMOND, rig.specAt(C, 5).material(), "C owns n5");
        assertEquals(Material.PAPER, rig.specAt(C, 6).material(), "n6 not yet revealed");
        assertEquals(5, binding.appliedRevision(C), "current revision, no backlog replay");
        assertEquals(aWritesBefore, rig.writeCount(A), "existing viewers untouched by the join");
        binding.close();
    }

    @Test
    void sessionDerivationDropsDepartedViewer() {
        Rig rig = new Rig();
        rig.open(A, "live");
        rig.open(B, "live");
        DerivedBroadcast<BoardState, RenderPlan> binding = rig.newBoardBinding();
        binding.flush();
        assertEquals(Set.of(A, B), rig.viewers.liveViewers("live"));

        rig.writers.get(A).clearWrites();
        rig.writers.get(B).clearWrites();
        rig.open(A, "hub"); // A navigates away: registry derivation no longer yields A for "live"
        rig.publishRevealed(List.of("n1"));
        binding.flush();

        assertFalse(binding.isSubscribed(A), "departed viewer dropped by derived membership");
        assertEquals(0, rig.writeCount(A));
        assertEquals(2, rig.writeCount(B), "B still patched: header + n1");
        assertEquals(Set.of(B), rig.viewers.liveViewers("live"));
        binding.close();
    }

    @Test
    void t5ResyncOnGapOnRealStore() {
        record State(Map<UUID, String> slice) {
        }
        SessionRegistry registry = new SessionRegistry();
        for (UUID u : List.of(A, B)) {
            GuiSession s = registry.compute(u);
            StubScreen screen = new StubScreen("live", u);
            assertTrue(s.completeOpen(s.beginNavigate(screen, null)));
        }
        SessionViewerSource viewers = SessionViewerSource.byScreenId(registry);
        InMemoryObservableStore<State> store = new InMemoryObservableStore<>(new State(Map.of(A, "a0")));
        RecordingSink<String> sink = new RecordingSink<>();
        InterestBinding<State, String> binding = new InterestBinding<>(new StoreModelSource<>(store), "live",
                (viewer, s) -> Optional.ofNullable(s.slice().get(viewer)), sink, viewers, 2);
        binding.flush();
        assertEquals("a0", sink.last(A));
        assertEquals(0, sink.count(B), "B uninterested: skipped");

        for (int i = 1; i <= 5; i++) {
            String v = "a" + i;
            store.publish(s -> new State(Map.of(A, v)));
        }
        ProjectionBinding.FlushReport report = binding.flush();
        assertEquals(1, report.resyncs(), "lag 5 > window 2 counts a resync");
        assertEquals(1, binding.resyncCount(A));
        assertEquals("a5", sink.last(A), "resync renders latest snapshot");
        assertEquals(2, sink.count(A), "burst coalesced despite the gap");
        binding.close();
    }

    @Test
    void dynamicListPinningOnRealStore() {
        DynamicListBinding.Entry<String, String> e1 = new DynamicListBinding.Entry<>("k05", "v-k05");
        List<DynamicListBinding.Entry<String, String>> initial = List.of(
                new DynamicListBinding.Entry<>("k01", "v-k01"),
                new DynamicListBinding.Entry<>("k02", "v-k02"),
                new DynamicListBinding.Entry<>("k03", "v-k03"),
                new DynamicListBinding.Entry<>("k04", "v-k04"),
                e1,
                new DynamicListBinding.Entry<>("k06", "v-k06"));
        InMemoryObservableStore<List<DynamicListBinding.Entry<String, String>>> store =
                new InMemoryObservableStore<>(initial);
        DynamicListBinding<String, String> binding =
                new DynamicListBinding<>(Comparator.<String>naturalOrder(), 3);
        var page = binding.initialPage(store.snapshot(), "k03", store.revision());
        assertEquals(List.of("k04", "k05", "k06"),
                page.entries().stream().map(DynamicListBinding.Entry::key).toList());
        assertEquals(0, binding.pinnedRev());

        store.publish(s -> {
            List<DynamicListBinding.Entry<String, String>> next = new ArrayList<>();
            next.add(new DynamicListBinding.Entry<>("k00", "v-k00")); // insert before cursor
            next.addAll(s.stream().map(e -> e.key().equals("k05")
                    ? new DynamicListBinding.Entry<>("k05", "CHANGED") : e).toList());
            return List.copyOf(next);
        });

        var ops = binding.refresh(store.snapshot(), store.revision());
        assertEquals(1, store.revision());
        assertEquals(1, binding.pinnedRev(), "pinned to the store's collection revision");
        assertEquals(List.of(new DynamicListBinding.Upsert<>("k05", 1, "CHANGED")), ops,
                "insert before cursor does not shift the pinned window; only the changed key patches");
    }

    @Test
    void syncRoomApplyResultSemanticsOnRealTypes() {
        AtomicLong now = new AtomicLong(1_000);
        SyncRoom<String> room = new SyncRoom<>("r", now::get, 10_000, 5_000);
        room.declareCell("title", SyncRoom.CellPolicy.OCC);
        room.join(A, SyncRoom.Role.EDITOR);
        room.join(B, SyncRoom.Role.EDITOR);
        room.join(C, SyncRoom.Role.VIEWER);

        var intent = new SyncRoom.Intent<>("r", A, 0, "title", SyncRoom.OpKind.SET, "A", 0, "k1");
        ApplyResult<String> first = room.submit(intent);
        assertTrue(first.accepted());
        assertTrue(first.rejectionReason().isEmpty());

        ApplyResult<String> replay = room.submit(intent);
        assertTrue(replay instanceof ApplyResult.Applied<?> applied && applied.replayed(),
                "idempotent retry replays the stored Applied outcome");
        assertEquals(((ApplyResult.Applied<?>) first).seq(),
                ((ApplyResult.Applied<?>) replay).seq(), "replay carries the original seq");

        ApplyResult<String> stale = room.submit(
                new SyncRoom.Intent<>("r", B, 0, "title", SyncRoom.OpKind.SET, "B", 0, "k2"));
        assertFalse(stale.accepted());
        assertEquals(Optional.of(ApplyResult.Reason.STALE_REV), stale.rejectionReason());
        assertTrue(stale instanceof ApplyResult.Rejected<?> r && !r.detail().isBlank(),
                "Rejected.detail is the ctx.deny message source (events seam)");

        ApplyResult<String> viewerWrite = room.submit(
                new SyncRoom.Intent<>("r", C, 0, "title", SyncRoom.OpKind.SET, "C", 1, "k3"));
        assertEquals(Optional.of(ApplyResult.Reason.FORBIDDEN), viewerWrite.rejectionReason());

        room.updatePresence(A, "title");
        assertTrue(room.presenceOf(A).isPresent());
        now.addAndGet(5_001);
        assertTrue(room.presenceOf(A).isEmpty(), "presence expires by TTL");
    }
}

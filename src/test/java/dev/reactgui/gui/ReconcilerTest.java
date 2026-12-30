package dev.reactgui.gui;

import dev.reactgui.Binding;
import dev.reactgui.ItemKind;
import dev.reactgui.SlotSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReconcilerTest {

    private static SlotSpec spec(String key) {
        return new SlotSpec(key, Material.PAPER);
    }

    private static SlotSpec spec(String key, int amount) {
        var base = new SlotSpec(key, Material.PAPER);
        return new SlotSpec(key, base.material(), amount, base.name(), base.lore(),
                base.glint(), base.itemModel(), base.hideTooltip(), base.hideExtras(), base.kind());
    }

    private static List<SlotSpec> slots(int n) {
        List<SlotSpec> list = new ArrayList<>(Collections.nCopies(n, null));
        return list;
    }

    @Test
    void identicalPlansProduceZeroPatches() {
        List<SlotSpec> prev = slots(54);
        prev.set(17, spec("board:17"));
        List<SlotSpec> next = slots(54);
        next.set(17, spec("board:17")); // equal value, fresh instance
        Patch patch = Reconciler.diff(prev, next, Map.of(), Map.of());
        assertTrue(patch.isEmpty());
        assertEquals(0, patch.patched());
        assertEquals(54, patch.compared());
        assertEquals(54, patch.skipped());
        assertEquals(1.0, patch.bailoutRate());
    }

    @Test
    void singleTogglePatchesExactlyOneSlot() {
        List<SlotSpec> prev = slots(54);
        for (int i = 0; i < 45; i++) prev.set(i, spec("board:" + (i + 1)));
        List<SlotSpec> next = new ArrayList<>(prev);
        next.set(20, spec("board:21", 2)); // amount-only change (board number trap, ADR A9)
        Patch patch = Reconciler.diff(prev, next, Map.of(), Map.of());
        assertEquals(1, patch.patched());
        assertEquals(20, patch.slotChanges().get(0).slot());
        assertEquals(2, patch.slotChanges().get(0).spec().amount());
        assertEquals(53, patch.skipped());
    }

    @Test
    void amountOnlyChangeMustPatch() {
        // isSimilar() ignores amount; structural SlotSpec equality must not.
        List<SlotSpec> prev = slots(9);
        prev.set(0, spec("board:7", 1));
        List<SlotSpec> next = slots(9);
        next.set(0, spec("board:7", 7));
        Patch patch = Reconciler.diff(prev, next, Map.of(), Map.of());
        assertEquals(1, patch.patched());
        assertEquals(0, patch.slotChanges().get(0).slot());
    }

    @Test
    void amountOnlyChangesPatchExactlyTheChangedSlots() {
        List<SlotSpec> prev = slots(54);
        for (int i = 0; i < 54; i++) prev.set(i, spec("cell:" + i, 1));
        List<SlotSpec> next = new ArrayList<>(prev);
        for (int slot : new int[]{3, 17, 41}) next.set(slot, spec("cell:" + slot, 9));
        Patch patch = Reconciler.diff(prev, next, Map.of(), Map.of());
        assertEquals(54, patch.compared());
        assertEquals(3, patch.patched());
        assertEquals(51, patch.skipped());
        assertEquals(List.of(3, 17, 41), patch.slotChanges().stream().map(s -> s.slot()).toList());
        assertEquals(51.0 / 54.0, patch.bailoutRate(), 1e-9);
    }

    @Test
    void keyChangeAtSameSlotPatchesEvenWithSameMaterial() {
        List<SlotSpec> prev = slots(9);
        prev.set(4, spec("ticket:1"));
        List<SlotSpec> next = slots(9);
        next.set(4, spec("ticket:2"));
        Patch patch = Reconciler.diff(prev, next, Map.of(), Map.of());
        assertEquals(1, patch.patched());
        assertEquals("ticket:2", patch.slotChanges().get(0).spec().key());
    }

    @Test
    void fillAndClearAreSinglePatches() {
        SlotSpec filler = spec("filler");
        List<SlotSpec> empty = slots(9);
        List<SlotSpec> filled = slots(9);
        filled.set(0, filler);
        assertEquals(1, Reconciler.diff(empty, filled, Map.of(), Map.of()).patched());
        Patch clear = Reconciler.diff(filled, empty, Map.of(), Map.of());
        assertEquals(1, clear.patched());
        assertNull(clear.slotChanges().get(0).spec());
    }

    @Test
    void actionsOnlyChangeIsCommitWithoutVisualPatch() {
        Consumer<dev.reactgui.ClickCtx> handler = ctx -> { };
        Binding before = Binding.of(ItemKind.BUTTON, handler);
        Binding after = Binding.of(ItemKind.NAV, handler);
        List<SlotSpec> same = slots(9);
        Patch patch = Reconciler.diff(same, same, Map.of(4, before), Map.of(4, after));
        assertTrue(patch.isVisualEmpty());
        assertFalse(patch.isEmpty());
        assertEquals(after, patch.actionChanges().get(4));
        // Removal is reported with a null marker, not silently dropped.
        Patch removal = Reconciler.diff(same, same, Map.of(4, before), Map.of());
        assertTrue(removal.actionChanges().containsKey(4));
        assertNull(removal.actionChanges().get(4));
    }

    @Test
    void freshHandlerLambdaReportsActionChurnButNoVisualPatch() {
        // Documented semantics: strict equality incl. handler reference.
        Binding a = Binding.of(ItemKind.BUTTON, ctx -> { });
        Binding b = Binding.of(ItemKind.BUTTON, ctx -> { });
        List<SlotSpec> same = slots(9);
        same.set(2, spec("cta"));
        Patch patch = Reconciler.diff(same, same, Map.of(2, a), Map.of(2, b));
        assertTrue(patch.isVisualEmpty());
        assertEquals(1, patch.actionChanges().size());
    }

    @Test
    void slotCountMismatchFailsClosed() {
        assertThrows(IllegalArgumentException.class,
                () -> Reconciler.diff(slots(9), slots(54), Map.of(), Map.of()));
    }

    @Test
    void loreOrderIsSignificant() {
        SlotSpec a = new SlotSpec("k", Material.PAPER, 1, Component.text("n"),
                List.of(Component.text("one"), Component.text("two")), null, null, false, java.util.Set.of(), ItemKind.INFO);
        SlotSpec b = new SlotSpec("k", Material.PAPER, 1, Component.text("n"),
                List.of(Component.text("two"), Component.text("one")), null, null, false, java.util.Set.of(), ItemKind.INFO);
        assertNotEquals(a, b);
        List<SlotSpec> prev = slots(9); prev.set(0, a);
        List<SlotSpec> next = slots(9); next.set(0, b);
        assertEquals(1, Reconciler.diff(prev, next, Map.of(), Map.of()).patched());
    }
}

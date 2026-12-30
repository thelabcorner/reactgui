package dev.reactgui.panvas;

import dev.reactgui.Binding;
import dev.reactgui.ClickCtx;
import dev.reactgui.ItemKind;
import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import dev.reactgui.panvas.PanvasAdapter.Handlers;
import dev.reactgui.panvas.PanvasPlan.Tile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tile -&gt; SlotSpec/Binding completion (contracts/api-v1 S7, ADR-0002 addendum 2):
 * pan arrows are LEFT-only by default, SHIFT_LEFT pages only on opt-in, cell values flow
 * through the caller's spec/action functions, and the canonical footer wins dock slots
 * when {@code pagedFooterWins} is set.
 */
class PanvasSlotAdapterTest {

    private static final Bounds CONTENT = Bounds.of(0, 0, 30, 10);
    private static final int DOCK = 5 * PanvasPlan.COLUMNS; // 45 for the 9x5 window

    private static Canvas<String> canvasWithA() {
        return SparseCanvas.<String>builder().put(9, 3, "a").bounds(CONTENT).build();
    }

    private static List<Tile> tiles(Viewport view) {
        return PanvasPlan.of(view, CONTENT, 2, true);
    }

    private static SlotSpec stubSpec(String value) {
        return new SlotSpec("cell:" + value, Material.STONE, 1, Component.text(value),
                List.of(), null, null, false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.BUTTON);
    }

    private static Handlers<String> handlers(List<Viewport> panned, List<String> events,
                                             Function<String, Consumer<ClickCtx>> cellAction,
                                             boolean pagePanEnabled, boolean pagedFooterWins) {
        return new Handlers<>(
                PanvasSlotAdapterTest::stubSpec,
                cellAction,
                panned::add,
                null,
                ctx -> events.add("home"),
                null,
                Material.GRAY_STAINED_GLASS_PANE,
                2, pagePanEnabled, pagedFooterWins);
    }

    private static Handlers<String> handlers(List<Viewport> panned, List<String> events,
                                             boolean pagePanEnabled, boolean pagedFooterWins) {
        return handlers(panned, events,
                v -> ctx -> events.add("cell:" + v), pagePanEnabled, pagedFooterWins);
    }

    private static RenderPlan placed(List<Tile> tiles, Canvas<String> canvas, Handlers<String> h) {
        RenderPlan.Builder plan = RenderPlan.builder(6, Component.text("Panvas"));
        PanvasAdapter.place(plan, tiles, canvas, h);
        return plan.build();
    }

    private static String plain(Component c) {
        return c == null ? "" : PlainTextComponentSerializer.plainText().serialize(c);
    }

    private static String loreText(SlotSpec spec) {
        StringBuilder sb = new StringBuilder();
        spec.lore().forEach(l -> sb.append(plain(l)).append('\n'));
        return sb.toString();
    }

    private static ClickCtx fakeCtx(ClickType type, int slot, List<String> events) {
        return new ClickCtx() {
            @Override public UUID viewerId() { return UUID.randomUUID(); }
            @Override public int slot() { return slot; }
            @Override public ClickType click() { return type; }
            @Override public boolean shift() { return type == ClickType.SHIFT_LEFT; }
            @Override public void navigate(String screenId, Supplier<RenderPlan> next) { events.add("navigate:" + screenId); }
            @Override public void back() { events.add("back"); }
            @Override public void close() { events.add("close"); }
            @Override public void deny(String reason) { events.add("deny:" + reason); }
            @Override public boolean submit(String key, Runnable action) { action.run(); return true; }
        };
    }

    private static Tile.Pan panRight(List<Tile> tiles) {
        return (Tile.Pan) tiles.stream()
                .filter(Tile.Pan.class::isInstance)
                .filter(t -> ((Tile.Pan) t).direction() == Direction.RIGHT)
                .findFirst().orElseThrow();
    }

    @Test
    void panArrowIsLeftOnlyByDefaultAndStepsOnLeft() {
        List<Viewport> panned = new ArrayList<>();
        List<String> events = new ArrayList<>();
        List<Tile> tiles = tiles(new Viewport(9, 5, 9, 3));
        RenderPlan plan = placed(tiles, canvasWithA(), handlers(panned, events, false, false));

        Tile.Pan pan = panRight(tiles);
        Binding binding = plan.bindings().get(pan.slot());
        assertEquals(ItemKind.NAV, binding.kind());
        assertTrue(binding.accepts(ClickType.LEFT));
        assertFalse(binding.accepts(ClickType.SHIFT_LEFT), "SHIFT opt-in must default OFF");

        binding.handler().accept(fakeCtx(ClickType.LEFT, pan.slot(), events));
        assertEquals(List.of(pan.step()), panned);

        SlotSpec spec = plan.at(pan.slot());
        assertEquals(Material.ARROW, spec.material());
        assertEquals("panvas:pan:right", spec.key());
        assertEquals("Pan right", plain(spec.name()));
        assertFalse(loreText(spec).contains("Shift-click"), "no shift promise when opt-in is off: " + loreText(spec));
    }

    @Test
    void panArrowPagesOnShiftWhenOptedIn() {
        List<Viewport> panned = new ArrayList<>();
        List<String> events = new ArrayList<>();
        List<Tile> tiles = tiles(new Viewport(9, 5, 9, 3));
        RenderPlan plan = placed(tiles, canvasWithA(), handlers(panned, events, true, false));

        Tile.Pan pan = panRight(tiles);
        Binding binding = plan.bindings().get(pan.slot());
        assertTrue(binding.accepts(ClickType.LEFT));
        assertTrue(binding.accepts(ClickType.SHIFT_LEFT));

        binding.handler().accept(fakeCtx(ClickType.SHIFT_LEFT, pan.slot(), events));
        assertEquals(List.of(pan.page()), panned);
        assertTrue(loreText(plan.at(pan.slot())).contains("Shift-click moves a whole window"));
    }

    @Test
    void cellValueFlowsThroughCallerSpecAndAction() {
        List<Viewport> panned = new ArrayList<>();
        List<String> events = new ArrayList<>();
        RenderPlan plan = placed(tiles(new Viewport(9, 5, 9, 3)), canvasWithA(), handlers(panned, events, false, false));

        assertEquals("cell:a", plan.at(0).key());
        Binding binding = plan.bindings().get(0);
        assertEquals(ItemKind.BUTTON, binding.kind());
        assertTrue(binding.accepts(ClickType.LEFT));
        assertFalse(binding.accepts(ClickType.SHIFT_LEFT));
        binding.handler().accept(fakeCtx(ClickType.LEFT, 0, events));
        assertEquals(List.of("cell:a"), events);
    }

    @Test
    void emptyCellIsFillerAndActionlessCellIsSpecOnly() {
        List<Viewport> panned = new ArrayList<>();
        List<String> events = new ArrayList<>();
        // No cells anywhere: Tile.Cell slots read null from the canvas and become filler.
        Canvas<String> empty = SparseCanvas.<String>builder().bounds(CONTENT).build();
        RenderPlan emptyPlan = placed(tiles(new Viewport(9, 5, 9, 3)), empty, handlers(panned, events, false, false));
        assertEquals(Material.GRAY_STAINED_GLASS_PANE, emptyPlan.at(0).material());
        assertNull(emptyPlan.bindings().get(0));

        // Value present but no action function: caller's spec placed, no binding.
        RenderPlan inert = placed(tiles(new Viewport(9, 5, 9, 3)), canvasWithA(),
                handlers(panned, events, null, false, false));
        assertEquals("cell:a", inert.at(0).key());
        assertNull(inert.bindings().get(0));
    }

    @Test
    void canonicalFooterWinsDockControlsWhenPaged() {
        List<Viewport> panned = new ArrayList<>();
        List<String> events = new ArrayList<>();
        List<Tile> tiles = tiles(new Viewport(9, 5, 9, 3));

        RenderPlan paged = placed(tiles, canvasWithA(), handlers(panned, events, false, true));
        for (int slot : new int[]{DOCK, DOCK + 4, DOCK + 7, DOCK + 8}) {
            assertEquals(Material.GRAY_STAINED_GLASS_PANE, paged.at(slot).material(),
                    "dock slot " + slot + " must yield to the canonical footer");
            assertNull(paged.bindings().get(slot), "footer-owned slot " + slot + " must carry no panvas binding");
        }
        assertTrue(paged.bindings().containsKey(DOCK + 6), "pan arrows stay bound under footer-wins");

        RenderPlan docked = placed(tiles, canvasWithA(), handlers(panned, events, false, false));
        assertEquals(ItemKind.NAV, docked.bindings().get(DOCK).kind());
        assertEquals(ItemKind.NAV, docked.bindings().get(DOCK + 7).kind());
        assertEquals(ItemKind.CLOSE, docked.bindings().get(DOCK + 8).kind());
        assertNull(docked.bindings().get(DOCK + 4), "info centre is display-only");
    }

    @Test
    void dockChromeSpecsAndHandlersRouteThroughCtx() {
        List<Viewport> panned = new ArrayList<>();
        List<String> events = new ArrayList<>();
        RenderPlan plan = placed(tiles(new Viewport(9, 5, 9, 3)), canvasWithA(), handlers(panned, events, false, false));

        assertEquals(Material.COMPASS, plan.at(DOCK + 7).material());
        assertEquals("Home", plain(plan.at(DOCK + 7).name()));
        plan.bindings().get(DOCK + 7).handler().accept(fakeCtx(ClickType.LEFT, DOCK + 7, events));

        assertEquals(Material.BARRIER, plan.at(DOCK + 8).material());
        assertEquals(ItemKind.CLOSE, plan.at(DOCK + 8).kind());
        plan.bindings().get(DOCK + 8).handler().accept(fakeCtx(ClickType.LEFT, DOCK + 8, events));

        plan.bindings().get(DOCK).handler().accept(fakeCtx(ClickType.LEFT, DOCK, events));
        assertEquals(List.of("home", "close", "back"), events);
    }

    @Test
    void edgeArrowIsInertInfoAndEmptyCanvasShowsNotice() {
        List<Viewport> panned = new ArrayList<>();
        List<String> events = new ArrayList<>();
        RenderPlan edgePlan = placed(tiles(new Viewport(9, 5, 0, 0)), canvasWithA(), handlers(panned, events, false, false));
        SlotSpec edge = edgePlan.at(DOCK + 2);
        assertEquals(Material.GRAY_DYE, edge.material());
        assertEquals(ItemKind.INFO, edge.kind());
        assertEquals("panvas:edge:left", edge.key());
        assertEquals("No more that way", plain(edge.name()));
        assertNull(edgePlan.bindings().get(DOCK + 2));

        Canvas<String> empty = SparseCanvas.<String>builder().bounds(Bounds.EMPTY).build();
        List<Tile> emptyTiles = PanvasPlan.of(new Viewport(9, 5, 0, 0), Bounds.EMPTY, 2, false);
        RenderPlan noticePlan = placed(emptyTiles, empty, handlers(panned, events, false, false));
        int noticeSlot = ((5 - 1) / 2) * 9 + 4;
        assertEquals("panvas:notice", noticePlan.at(noticeSlot).key());
        assertEquals(ItemKind.INFO, noticePlan.at(noticeSlot).kind());
        assertNull(noticePlan.bindings().get(noticeSlot));
    }
}

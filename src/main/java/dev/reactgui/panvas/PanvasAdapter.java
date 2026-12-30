package dev.reactgui.panvas;

import dev.reactgui.Binding;
import dev.reactgui.ClickCtx;
import dev.reactgui.ItemKind;
import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import dev.reactgui.dx.ItemBuilder;
import dev.reactgui.panvas.PanvasPlan.Chrome;
import dev.reactgui.panvas.PanvasPlan.Tile;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Comet-side adapter for a {@link PanvasPlan}: it interprets one tile under one click
 * ({@link #interpret}) and places tiles as specs/bindings on a {@link RenderPlan.Builder}
 * ({@link #place}), without ever touching an Inventory.
 *
 * <p>This replaces the original SpyglassChillums Bukkit adapter (which mapped tiles onto its
 * {@code Menu}/{@code GuiStyle} stack — deliberately not vendored; see
 * {@code docs/decisions/ADR-0002-panvas-integration.md}). The layout itself comes unchanged from
 * {@link PanvasPlan#of}; this class carries the click policy across and completes the deferred
 * Tile-to-SlotSpec/Binding step (ADR-0002 addendum 2).
 *
 * <p>Policy (contracts/api-v1 §7, adapting the original adapter's click table): a left click on a
 * canvas cell runs the cell, on a pan arrow moves the view by one step, and on Back/Home/Close runs
 * that control. A shift-left click on a pan arrow moves a whole window, but only when the screen
 * explicitly opts in ({@code pagePanEnabled}); the default is OFF, matching the framework's
 * LEFT-default binding acceptance. Every other combination does nothing.
 *
 * <p>Precondition for {@link #interpret}: the caller has already applied the framework click gate,
 * so only LEFT and SHIFT_LEFT clicks reach it. Any other click type must be denied by the caller
 * and never interpreted here.
 */
public final class PanvasAdapter {

    /** What an interpreted click means. {@code NONE} covers every refused or inert combination. */
    public enum Outcome { CELL, PAN_STEP, PAN_PAGE, BACK, HOME, CLOSE, NONE }

    /**
     * The meaning of one click on one tile.
     *
     * @param outcome what the click does
     * @param target the view to show next; non-null only for {@code PAN_STEP} and {@code PAN_PAGE},
     *               already clamped by {@link PanvasPlan}
     */
    public record Decision(Outcome outcome, Viewport target) {
    }

    private PanvasAdapter() {
    }

    /**
     * Interprets {@code tile} under a left click ({@code shiftClick} false) or a shift-left click
     * (true). Page-panning on shift-left happens only when {@code pagePanEnabled} is true.
     */
    public static Decision interpret(Tile tile, boolean shiftClick, boolean pagePanEnabled) {
        Objects.requireNonNull(tile, "tile");
        return switch (tile) {
            case Tile.Cell cell -> shiftClick
                    ? new Decision(Outcome.NONE, null)
                    : new Decision(Outcome.CELL, null);
            case Tile.Pan pan -> interpretPan(pan, shiftClick, pagePanEnabled);
            case Tile.Edge edge -> new Decision(Outcome.NONE, null);
            case Tile.Filler filler -> new Decision(Outcome.NONE, null);
            case Tile.Fixed fixed -> interpretFixed(fixed, shiftClick);
        };
    }

    private static Decision interpretPan(Tile.Pan pan, boolean shiftClick, boolean pagePanEnabled) {
        if (!shiftClick) {
            return new Decision(Outcome.PAN_STEP, pan.step());
        }
        return pagePanEnabled
                ? new Decision(Outcome.PAN_PAGE, pan.page())
                : new Decision(Outcome.NONE, null);
    }

    private static Decision interpretFixed(Tile.Fixed fixed, boolean shiftClick) {
        if (shiftClick) {
            return new Decision(Outcome.NONE, null);
        }
        Outcome outcome = switch (fixed.chrome()) {
            case Chrome.BACK -> Outcome.BACK;
            case Chrome.HOME -> Outcome.HOME;
            case Chrome.CLOSE -> Outcome.CLOSE;
            case Chrome.INFO, Chrome.NOTICE -> Outcome.NONE;
        };
        return new Decision(outcome, null);
    }

    // ---- Tile -> SlotSpec/Binding placement (contracts/api-v1 S7, ADR-0002 addendum 2) ----

    /**
     * Everything {@link #place} needs from the hosting screen. The tile list must have been built
     * with {@link PanvasPlan#of} using the same {@code step}.
     *
     * @param cellSpec spec for a non-empty cell value; null return leaves the slot as filler
     * @param cellAction click handler for a cell value, or null for display-only cells (spec
     *                   placed, no binding); the function itself may be null (all cells inert)
     * @param onPan receives the already-clamped target view (step on LEFT, page on SHIFT_LEFT)
     * @param onBack Back handler; null means the framework back ({@link ClickCtx#back})
     * @param onHome Home handler (required; Home is always shown by the plan)
     * @param infoSpec dock-centre spec supplier (captures the current view); null = generic info
     * @param fillerMaterial material for filler/inert slots
     * @param step cells one left click on a pan arrow moves (must match the plan's step)
     * @param pagePanEnabled accept SHIFT_LEFT on pan arrows (page move); default OFF
     * @param pagedFooterWins when true, dock BACK/INFO/HOME/CLOSE tiles place filler with no
     *                        binding — the canonical paged footer owns those slots (§2 Layout)
     */
    public record Handlers<T>(
            Function<T, SlotSpec> cellSpec,
            Function<T, Consumer<ClickCtx>> cellAction,
            Consumer<Viewport> onPan,
            Consumer<ClickCtx> onBack,
            Consumer<ClickCtx> onHome,
            Supplier<SlotSpec> infoSpec,
            Material fillerMaterial,
            int step,
            boolean pagePanEnabled,
            boolean pagedFooterWins) {

        public Handlers {
            Objects.requireNonNull(cellSpec, "cellSpec");
            Objects.requireNonNull(onPan, "onPan");
            Objects.requireNonNull(onHome, "onHome");
            Objects.requireNonNull(fillerMaterial, "fillerMaterial");
            if (step < 1 || step > Viewport.MAX_COLUMNS) {
                throw new IllegalArgumentException(
                        "a pan step is 1 to " + Viewport.MAX_COLUMNS + " cells, not " + step);
            }
        }
    }

    /**
     * Places every tile on {@code plan}: cells from the canvas through {@code handlers}, pan
     * arrows as NAV bindings (LEFT, plus SHIFT_LEFT only when page-panning is enabled), inert
     * edge/filler tiles with no binding, and dock chrome (Back/Home/Close/Info/Notice) —
     * suppressed to filler when {@code pagedFooterWins} so the canonical footer owns placement.
     * The plan's row count must match the tile list size (rows*9).
     */
    public static <T> void place(RenderPlan.Builder plan, List<Tile> tiles, Canvas<T> canvas, Handlers<T> h) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(tiles, "tiles");
        Objects.requireNonNull(canvas, "canvas");
        Objects.requireNonNull(h, "handlers");
        SlotSpec filler = dev.reactgui.dx.Chrome.filler(h.fillerMaterial());
        for (Tile tile : tiles) {
            switch (tile) {
                case Tile.Cell cell -> placeCell(plan, cell, canvas, h, filler);
                case Tile.Pan pan -> plan.place(pan.slot(), panSpec(pan, h), panBinding(pan, h));
                case Tile.Edge edge -> plan.place(edge.slot(), edgeSpec(edge));
                case Tile.Filler fl -> plan.place(fl.slot(), filler);
                case Tile.Fixed fixed -> placeFixed(plan, fixed, h, filler);
            }
        }
    }

    private static <T> void placeCell(RenderPlan.Builder plan, Tile.Cell cell, Canvas<T> canvas,
                                      Handlers<T> h, SlotSpec filler) {
        T value = canvas.at(cell.x(), cell.y());
        SlotSpec spec = value == null ? null : h.cellSpec().apply(value);
        if (spec == null) {
            plan.place(cell.slot(), filler);
            return;
        }
        Consumer<ClickCtx> action = h.cellAction() == null ? null : h.cellAction().apply(value);
        if (action == null) {
            plan.place(cell.slot(), spec);
        } else {
            plan.place(cell.slot(), spec, Binding.of(ItemKind.BUTTON, action));
        }
    }

    private static void placeFixed(RenderPlan.Builder plan, Tile.Fixed fixed, Handlers<?> h, SlotSpec filler) {
        dev.reactgui.panvas.PanvasPlan.Chrome chrome = fixed.chrome();
        if (h.pagedFooterWins() && chrome != dev.reactgui.panvas.PanvasPlan.Chrome.NOTICE) {
            plan.place(fixed.slot(), filler);
            return;
        }
        switch (chrome) {
            case INFO -> plan.place(fixed.slot(),
                    h.infoSpec() != null ? Objects.requireNonNull(h.infoSpec().get(), "infoSpec returned null")
                            : defaultInfoSpec(h));
            case BACK -> plan.place(fixed.slot(), dev.reactgui.dx.Chrome.backSpec("Back"),
                    Binding.of(ItemKind.NAV, h.onBack() != null ? h.onBack() : ClickCtx::back));
            case HOME -> plan.place(fixed.slot(), homeSpec(), Binding.of(ItemKind.NAV, h.onHome()));
            case CLOSE -> plan.place(fixed.slot(), dev.reactgui.dx.Chrome.closeSpec(), Binding.of(ItemKind.CLOSE, ClickCtx::close));
            case NOTICE -> plan.place(fixed.slot(), noticeSpec());
        }
    }

    private static Binding panBinding(Tile.Pan pan, Handlers<?> h) {
        Consumer<ClickCtx> handler = ctx -> h.onPan()
                .accept(ctx.click() == ClickType.SHIFT_LEFT ? pan.page() : pan.step());
        return h.pagePanEnabled()
                ? Binding.accepting(ItemKind.NAV, handler, ClickType.LEFT, ClickType.SHIFT_LEFT)
                : Binding.of(ItemKind.NAV, handler);
    }

    private static SlotSpec panSpec(Tile.Pan pan, Handlers<?> h) {
        String dir = pan.direction().name().toLowerCase(Locale.ROOT);
        ItemBuilder b = ItemBuilder.of(Material.ARROW)
                .key("panvas:pan:" + dir).kind(ItemKind.NAV)
                .name("<primary>Pan " + dir);
        if (h.pagePanEnabled()) {
            int pageCells = pan.direction().dx != 0 ? pan.step().columns() : pan.step().rows();
            b.lore("<muted>Click moves " + h.step() + " cells · Shift-click moves a whole window (" + pageCells + ")");
        } else {
            b.lore("<muted>Click moves " + h.step() + " cells");
        }
        return b.cta("<accent>▸ <text>Click to pan " + dir).build();
    }

    private static SlotSpec edgeSpec(Tile.Edge edge) {
        String dir = edge.direction().name().toLowerCase(Locale.ROOT);
        return ItemBuilder.of(Material.GRAY_DYE)
                .key("panvas:edge:" + dir).kind(ItemKind.INFO)
                .name("<faint>No more that way")
                .build();
    }

    private static SlotSpec homeSpec() {
        return ItemBuilder.of(Material.COMPASS)
                .key("panvas:home").kind(ItemKind.NAV)
                .name("<primary>Home")
                .lore("<muted>Return to the home view")
                .cta("<accent>▸ <text>Click to go home")
                .build();
    }

    private static SlotSpec noticeSpec() {
        return ItemBuilder.of(Material.BARRIER)
                .key("panvas:notice").kind(ItemKind.INFO)
                .name("<text>Nothing to show")
                .lore("<muted>This view has no cells yet")
                .build();
    }

    private static SlotSpec defaultInfoSpec(Handlers<?> h) {
        ItemBuilder b = ItemBuilder.of(Material.PAPER)
                .key("panvas:info").kind(ItemKind.INFO)
                .name("<text>Pan view")
                .lore("<muted>Arrows move " + h.step() + " cells");
        if (h.pagePanEnabled()) {
            b.lore("<muted>Shift-click moves a whole window");
        }
        return b.build();
    }
}

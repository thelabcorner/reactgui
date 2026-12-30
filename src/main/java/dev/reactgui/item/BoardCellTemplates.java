package dev.reactgui.item;

import dev.reactgui.SlotSpec;

/**
 * Board-cell item templates (decisions/item-templates-feature; canonical ship example):
 * one-liner reuse without slot arithmetic. Each template pins its state and reads only the
 * cell number (+ phase, for the live/result lore variants) from the view; the derivation
 * itself stays in {@link BoardCells#derive} (sync/store selectors feed it). The produced
 * spec's key is stamped from {@link TemplateCtx#logicalKey()} (callers pass {@code board:<n>}).
 */
public final class BoardCellTemplates {

    private BoardCellTemplates() {}

    /** Minimal per-cell view a selector derives: number, phase, own-spot?, revealed/drawn?. */
    public record BoardCellView(int number, BoardCells.Phase phase, boolean selected, boolean revealedOrDrawn) {}

    /** Full derivation entry: view -> state -> spec (deterministic, pure). */
    public static SlotSpec specFor(BoardCellView view) {
        return BoardCells.spec(view.number(), view.phase(), view.selected(), view.revealedOrDrawn());
    }

    static SlotSpec withKey(SlotSpec spec, TemplateCtx ctx) {
        return new SlotSpec(ctx.logicalKey(), spec.material(), spec.amount(), spec.name(), spec.lore(),
                spec.glint(), spec.itemModel(), spec.hideTooltip(), spec.hideExtras(), spec.kind());
    }

    // NOTE: CellState constants are qualified (not static-imported): their names collide
    // with these template fields and would self-reference in the initializers.
    public static final ItemTemplate<BoardCellView> SELECTED =
            (view, ctx) -> withKey(BoardCells.specForState(
                    view.number(), view.phase(), BoardCells.CellState.SELECTED), ctx);
    public static final ItemTemplate<BoardCellView> UNSELECTED =
            (view, ctx) -> withKey(BoardCells.specForState(
                    view.number(), view.phase(), BoardCells.CellState.UNSELECTED), ctx);
    public static final ItemTemplate<BoardCellView> CAUGHT =
            (view, ctx) -> withKey(BoardCells.specForState(
                    view.number(), view.phase(), BoardCells.CellState.CAUGHT), ctx);
    public static final ItemTemplate<BoardCellView> DRAWN =
            (view, ctx) -> withKey(BoardCells.specForState(
                    view.number(), view.phase(), BoardCells.CellState.DRAWN), ctx);
    public static final ItemTemplate<BoardCellView> WAITING =
            (view, ctx) -> withKey(BoardCells.specForState(
                    view.number(), view.phase(), BoardCells.CellState.WAITING), ctx);
    public static final ItemTemplate<BoardCellView> MISSED =
            (view, ctx) -> withKey(BoardCells.specForState(
                    view.number(), view.phase(), BoardCells.CellState.MISSED), ctx);
    public static final ItemTemplate<BoardCellView> NEITHER =
            (view, ctx) -> withKey(BoardCells.specForState(
                    view.number(), view.phase(), BoardCells.CellState.NEITHER), ctx);

    /** Template that derives the state from the view (the normal selector-fed path). */
    public static final ItemTemplate<BoardCellView> DERIVED =
            (view, ctx) -> withKey(specFor(view), ctx);
}

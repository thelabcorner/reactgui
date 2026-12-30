package dev.reactgui.dx;

import dev.reactgui.SlotSpec;
import dev.reactgui.item.BoardCells;

/**
 * DELEGATING preview facade (coordinator dedupe ruling): board-cell specs are owned
 * canonically by {@link BoardCells} ({@code dev.reactgui.item}) — the single source
 * for state derivation and lore. This class retains ONLY slot geometry, which
 * BoardCells explicitly leaves to layout/dx. No parallel board logic lives here;
 * example screens call BoardCells directly and thereby prove the template system.
 */
public final class BoardCellTemplates {
    private BoardCellTemplates() {}

    /** Re-exported for dx callers; canonical value lives in BoardCells. */
    public static final int NUMBERS = BoardCells.BOARD_NUMBERS;

    /** Slot of board number n (1..45) in the standard 6-row geometry (header row 0). */
    public static int slotFor(int number) {
        if (number < 1 || number > NUMBERS) throw new IllegalArgumentException("number 1..45: " + number);
        return 8 + number;
    }

    /** Delegates to {@link BoardCells#spec} (derive + specForState in the canonical layer). */
    public static SlotSpec spec(int number, BoardCells.Phase phase, boolean selected, boolean revealedOrDrawn) {
        return BoardCells.spec(number, phase, selected, revealedOrDrawn);
    }

    /** Delegates to {@link BoardCells#specForState}. */
    public static SlotSpec cell(int number, BoardCells.Phase phase, BoardCells.CellState state) {
        return BoardCells.specForState(number, phase, state);
    }
}

package dev.reactgui.item;

import dev.reactgui.SlotSpec;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static dev.reactgui.item.BoardCells.CellState.*;
import static dev.reactgui.item.BoardCells.Phase.*;
import static org.junit.jupiter.api.Assertions.*;

/** Golden table I5 (extended): derivation x phases, amount==number, glint discipline. */
class BoardCellsTest {

    @Test void deriveGoldenTable() {
        // PICKER: revealed flag irrelevant.
        assertEquals(SELECTED, BoardCells.derive(PICKER, true, false));
        assertEquals(SELECTED, BoardCells.derive(PICKER, true, true));
        assertEquals(UNSELECTED, BoardCells.derive(PICKER, false, false));
        assertEquals(UNSELECTED, BoardCells.derive(PICKER, false, true));
        // LIVE: unrevealed own spot is WAITING, never MISSED.
        assertEquals(CAUGHT, BoardCells.derive(LIVE, true, true));
        assertEquals(DRAWN, BoardCells.derive(LIVE, false, true));
        assertEquals(WAITING, BoardCells.derive(LIVE, true, false));
        assertEquals(NEITHER, BoardCells.derive(LIVE, false, false));
        // RESULT: unrevealed own spot is finally MISSED.
        assertEquals(CAUGHT, BoardCells.derive(RESULT, true, true));
        assertEquals(DRAWN, BoardCells.derive(RESULT, false, true));
        assertEquals(MISSED, BoardCells.derive(RESULT, true, false));
        assertEquals(NEITHER, BoardCells.derive(RESULT, false, false));
    }

    @Test void specPerStateMaterialAmountGlintNameKey() {
        SlotSpec selected = BoardCells.spec(7, PICKER, true, false);
        assertEquals(Material.LIME_DYE, selected.material());
        assertEquals(Boolean.TRUE, selected.glint());
        assertEquals("7", ItemLint.plain(selected.name()));
        assertEquals("board:7", selected.key());

        SlotSpec caught = BoardCells.spec(7, RESULT, true, true);
        assertEquals(Material.DIAMOND, caught.material());
        assertEquals(Boolean.TRUE, caught.glint());
        assertEquals("7 · Caught", ItemLint.plain(caught.name()));
        assertEquals(2, caught.lore().size());

        SlotSpec drawn = BoardCells.spec(7, LIVE, false, true);
        assertEquals(Material.EMERALD, drawn.material());
        assertNotEquals(Boolean.TRUE, drawn.glint());
        assertEquals("7 · Drawn", ItemLint.plain(drawn.name()));

        SlotSpec waiting = BoardCells.spec(7, LIVE, true, false);
        assertEquals(Material.RED_DYE, waiting.material());
        assertEquals("7 · Your spot", ItemLint.plain(waiting.name()));

        SlotSpec missed = BoardCells.spec(7, RESULT, true, false);
        assertEquals(Material.RED_DYE, missed.material());
        assertEquals("7 · Missed", ItemLint.plain(missed.name()));

        SlotSpec neither = BoardCells.spec(7, LIVE, false, false);
        assertEquals(Material.PAPER, neither.material());
        assertTrue(neither.lore().isEmpty());
        assertNotEquals(Boolean.TRUE, neither.glint());
    }

    @Test void everyCellAmountEqualsNumberAndNameCarriesNumber() {
        for (BoardCells.Phase phase : BoardCells.Phase.values()) {
            List<SlotSpec> board = BoardCells.board45(phase, Set.of(1, 7, 45), Set.of(7, 20));
            assertEquals(45, board.size());
            for (int n = 1; n <= 45; n++) {
                SlotSpec cell = board.get(n - 1);
                assertEquals(n, cell.amount(), phase + " cell " + n);
                assertEquals("board:" + n, cell.key());
                assertTrue(ItemLint.plain(cell.name()).startsWith(Integer.toString(n)),
                        phase + " cell " + n + " name=" + ItemLint.plain(cell.name()));
                assertEquals(SlotSpec.DEFAULT_HIDE_EXTRAS, cell.hideExtras());
                assertTrue(ItemLint.validate(cell).isEmpty(),
                        phase + " cell " + n + ": " + ItemLint.validate(cell));
            }
        }
    }

    @Test void glintDisciplineOnlySelectedAndCaught() {
        long pickerGlints = BoardCells.board45(PICKER, Set.of(7, 12), Set.of())
                .stream().filter(s -> Boolean.TRUE.equals(s.glint())).count();
        assertEquals(2, pickerGlints);

        long liveGlints = BoardCells.board45(LIVE, Set.of(7, 12), Set.of(7, 20))
                .stream().filter(s -> Boolean.TRUE.equals(s.glint())).count();
        assertEquals(1, liveGlints); // caught 7 only; waiting 12 must not glint

        long resultGlints = BoardCells.board45(RESULT, Set.of(7, 12), Set.of(7, 20))
                .stream().filter(s -> Boolean.TRUE.equals(s.glint())).count();
        assertEquals(1, resultGlints);
    }

    @Test void waitingOnlyLiveMissedOnlyResult() {
        assertEquals(WAITING, BoardCells.derive(LIVE, true, false));
        assertNotEquals(WAITING, BoardCells.derive(RESULT, true, false));
        assertNotEquals(MISSED, BoardCells.derive(LIVE, true, false));
        assertNotEquals(MISSED, BoardCells.derive(PICKER, true, false));
        assertTrue(ItemLint.plain(BoardCells.spec(3, LIVE, true, false).name()).contains("Your spot"));
        assertTrue(ItemLint.plain(BoardCells.spec(3, RESULT, true, false).name()).contains("Missed"));
    }

    @Test void countTilesClampAmountButKeepTrueCountInName() {
        SlotSpec zero = BoardCells.caughtTile(0);
        assertEquals(1, zero.amount());
        assertEquals("0 caught", ItemLint.plain(zero.name()));
        assertNotEquals(Boolean.TRUE, zero.glint());

        SlotSpec three = BoardCells.caughtTile(3);
        assertEquals(3, three.amount());
        assertEquals(Boolean.TRUE, three.glint());

        SlotSpec missed = BoardCells.missedTile(4);
        assertEquals(4, missed.amount());
        assertEquals("4 missed", ItemLint.plain(missed.name()));
        assertNotEquals(Boolean.TRUE, missed.glint());
    }

    @Test void outOfRangeNumberRejected() {
        assertThrows(IllegalArgumentException.class, () -> BoardCells.spec(0, LIVE, false, false));
        assertThrows(IllegalArgumentException.class, () -> BoardCells.spec(46, LIVE, false, false));
    }
}

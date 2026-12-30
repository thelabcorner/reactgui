package dev.reactgui.panvas;

import dev.reactgui.panvas.PanvasAdapter.Outcome;
import dev.reactgui.panvas.PanvasPlan.Tile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Comet click policy over vendored {@link PanvasPlan} tiles: left runs cells, controls and
 * steps; shift-left pages only when the screen opts in (contracts/api-v1 §7).
 */
class PanvasAdapterTest {

    private static final Bounds CONTENT = Bounds.of(0, 0, 30, 10);

    private static List<Tile> plan(Viewport view, boolean hasBack) {
        return PanvasPlan.of(view, CONTENT, 2, hasBack);
    }

    private static Tile tileAt(List<Tile> tiles, int slot) {
        return tiles.get(slot);
    }

    @Test
    void leftClickOnCellRunsItAndShiftClickIsRefused() {
        Tile.Cell cell = (Tile.Cell) tileAt(plan(new Viewport(9, 5, 9, 3), true), 0);
        assertEquals(Outcome.CELL, PanvasAdapter.interpret(cell, false, false).outcome());
        assertNull(PanvasAdapter.interpret(cell, false, false).target());
        assertEquals(Outcome.NONE, PanvasAdapter.interpret(cell, true, true).outcome());
    }

    @Test
    void leftClickOnPanArrowStepsAndShiftPagesOnlyWhenEnabled() {
        List<Tile> tiles = plan(new Viewport(9, 5, 9, 3), true);
        Tile.Pan right = (Tile.Pan) tiles.stream()
                .filter(Tile.Pan.class::isInstance)
                .filter(t -> ((Tile.Pan) t).direction() == Direction.RIGHT)
                .findFirst()
                .orElseThrow();
        PanvasAdapter.Decision step = PanvasAdapter.interpret(right, false, false);
        assertEquals(Outcome.PAN_STEP, step.outcome());
        assertEquals(right.step(), step.target());
        assertEquals(new Viewport(9, 5, 11, 3), step.target());

        assertEquals(Outcome.NONE, PanvasAdapter.interpret(right, true, false).outcome());

        PanvasAdapter.Decision page = PanvasAdapter.interpret(right, true, true);
        assertEquals(Outcome.PAN_PAGE, page.outcome());
        assertEquals(right.page(), page.target());
        assertEquals(new Viewport(9, 5, 18, 3), page.target());
    }

    @Test
    void arrowAtTheEdgeIsInertAtBothClicks() {
        List<Tile> tiles = plan(new Viewport(9, 5, 0, 0), true);
        Tile.Edge left = (Tile.Edge) tiles.stream()
                .filter(Tile.Edge.class::isInstance)
                .filter(t -> ((Tile.Edge) t).direction() == Direction.LEFT)
                .findFirst()
                .orElseThrow();
        assertEquals(Outcome.NONE, PanvasAdapter.interpret(left, false, true).outcome());
        assertEquals(Outcome.NONE, PanvasAdapter.interpret(left, true, true).outcome());
    }

    @Test
    void dockControlsRunOnLeftOnly() {
        List<Tile> tiles = plan(new Viewport(9, 5, 9, 3), true);
        int dock = 5 * PanvasPlan.COLUMNS;
        assertEquals(Outcome.BACK, PanvasAdapter.interpret(tileAt(tiles, dock), false, false).outcome());
        assertEquals(Outcome.NONE, PanvasAdapter.interpret(tileAt(tiles, dock), true, true).outcome());
        assertEquals(Outcome.NONE, PanvasAdapter.interpret(tileAt(tiles, dock + 1), false, false).outcome());
        assertEquals(Outcome.NONE, PanvasAdapter.interpret(tileAt(tiles, dock + 4), false, false).outcome());
        assertEquals(Outcome.HOME, PanvasAdapter.interpret(tileAt(tiles, dock + 7), false, false).outcome());
        assertEquals(Outcome.CLOSE, PanvasAdapter.interpret(tileAt(tiles, dock + 8), false, false).outcome());
        assertEquals(Outcome.NONE, PanvasAdapter.interpret(tileAt(tiles, dock + 8), true, true).outcome());
        for (Tile tile : tiles) {
            assertNotNull(PanvasAdapter.interpret(tile, false, false).outcome());
        }
        assertTrue(tiles.stream().allMatch(t -> t.slot() >= 0));
    }

    @Test
    void hiddenBackBecomesFillerAndEmptyCanvasNoticeIsInert() {
        List<Tile> noBack = plan(new Viewport(9, 5, 9, 3), false);
        assertEquals(Outcome.NONE,
                PanvasAdapter.interpret(tileAt(noBack, 5 * PanvasPlan.COLUMNS), false, false).outcome());

        List<Tile> empty = PanvasPlan.of(new Viewport(9, 5, 0, 0), Bounds.EMPTY, 2, false);
        assertTrue(empty.stream()
                .filter(Tile.Fixed.class::isInstance)
                .map(Tile.Fixed.class::cast)
                .anyMatch(f -> f.chrome() == PanvasPlan.Chrome.NOTICE
                        && PanvasAdapter.interpret(f, false, false).outcome() == Outcome.NONE));
    }
}

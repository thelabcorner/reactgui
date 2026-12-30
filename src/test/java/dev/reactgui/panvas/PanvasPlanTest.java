package dev.reactgui.panvas;

import dev.reactgui.panvas.PanvasPlan.Chrome;
import dev.reactgui.panvas.PanvasPlan.Tile;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PanvasPlanTest {

    /** 21 columns by 11 rows, larger than the 9x5 window in both directions. */
    private static final Bounds CONTENT = Bounds.of(0, 0, 20, 10);

    private static Tile at(List<Tile> tiles, int slot) {
        return tiles.get(slot);
    }

    @Test
    void defaultWindowLaysOutEveryDockSlot() {
        List<Tile> tiles = PanvasPlan.of(new Viewport(9, 5, 0, 0), CONTENT, 2, false);

        assertEquals(54, tiles.size(), "a 9x5 window needs a six-row chest");
        assertEquals(new Tile.Cell(0, 0, 0), at(tiles, 0));
        assertEquals(new Tile.Cell(8, 8, 0), at(tiles, 8));
        assertEquals(new Tile.Cell(44, 8, 4), at(tiles, 44));
        assertEquals(new Tile.Filler(45), at(tiles, 45), "no Back: its slot is a filler");
        assertEquals(new Tile.Filler(46), at(tiles, 46));
        assertEquals(new Tile.Edge(47, Direction.LEFT), at(tiles, 47), "the view is at the left edge");
        assertEquals(new Tile.Edge(48, Direction.UP), at(tiles, 48), "the view is at the top edge");
        assertEquals(new Tile.Fixed(49, Chrome.INFO), at(tiles, 49));
        assertInstanceOf(Tile.Pan.class, at(tiles, 50));
        assertInstanceOf(Tile.Pan.class, at(tiles, 51));
        assertEquals(new Tile.Fixed(52, Chrome.HOME), at(tiles, 52));
        assertEquals(new Tile.Fixed(53, Chrome.CLOSE), at(tiles, 53));
    }

    @Test
    void panTargetsAreOneStepOrOnePageFromTheView() {
        List<Tile> tiles = PanvasPlan.of(new Viewport(9, 5, 0, 0), CONTENT, 2, false);

        Tile.Pan right = (Tile.Pan) at(tiles, 51);
        assertEquals(Direction.RIGHT, right.direction());
        assertEquals(new Viewport(9, 5, 2, 0), right.step(), "a left click moves two cells");
        assertEquals(new Viewport(9, 5, 9, 0), right.page(), "a shift-click moves a window of nine");

        Tile.Pan down = (Tile.Pan) at(tiles, 50);
        assertEquals(new Viewport(9, 5, 0, 2), down.step());
        assertEquals(new Viewport(9, 5, 0, 5), down.page(), "a window of five rows down");
    }

    @Test
    void panTargetsAreClampedAtTheFarEdge() {
        List<Tile> tiles = PanvasPlan.of(new Viewport(9, 5, 12, 6), CONTENT, 2, true);

        assertEquals(new Tile.Edge(51, Direction.RIGHT), at(tiles, 51), "already showing the last column");
        assertEquals(new Tile.Edge(50, Direction.DOWN), at(tiles, 50), "already showing the last row");

        Tile.Pan left = (Tile.Pan) at(tiles, 47);
        assertEquals(new Viewport(9, 5, 10, 6), left.step());
        assertEquals(new Viewport(9, 5, 3, 6), left.page());
        Tile.Pan up = (Tile.Pan) at(tiles, 48);
        assertEquals(new Viewport(9, 5, 12, 4), up.step());
        assertEquals(new Viewport(9, 5, 12, 1), up.page());
    }

    @Test
    void aShortMoveAndAPageCanBothStopAtTheEdge() {
        // Origin 10 with a step of 2 reaches 12; a page of 9 would reach 19, which the edge clamps to 12.
        List<Tile> tiles = PanvasPlan.of(new Viewport(9, 5, 10, 0), CONTENT, 2, false);
        Tile.Pan right = (Tile.Pan) at(tiles, 51);
        assertEquals(12, right.step().originX());
        assertEquals(12, right.page().originX());
    }

    @Test
    void backReplacesItsFillerWhenShown() {
        List<Tile> tiles = PanvasPlan.of(new Viewport(9, 5, 0, 0), CONTENT, 2, true);
        assertEquals(new Tile.Fixed(45, Chrome.BACK), at(tiles, 45));
    }

    @Test
    void anEmptyCanvasShowsOneNoticeAndNoCellsAndNoMoves() {
        List<Tile> tiles = PanvasPlan.of(new Viewport(9, 5, 0, 0), Bounds.EMPTY, 2, false);

        assertEquals(54, tiles.size());
        assertEquals(new Tile.Fixed(22, Chrome.NOTICE), at(tiles, 22), "centre of a 9x5 window");
        long cells = tiles.stream().filter(t -> t instanceof Tile.Cell).count();
        assertEquals(0, cells);
        for (int slot : new int[] {47, 48, 50, 51}) {
            assertInstanceOf(Tile.Edge.class, at(tiles, slot), "no pan moves over nothing, slot " + slot);
        }
    }

    @Test
    void contentNarrowerThanTheWindowShowsCellsOnlyInsideIt() {
        // One row of three cells (x 10..12, y 5). The clamped view centres them on window columns 3..5 of row 2.
        Bounds narrow = Bounds.of(10, 5, 12, 5);
        List<Tile> tiles = PanvasPlan.of(new Viewport(9, 5, 0, 0), narrow, 2, false);

        assertEquals(new Tile.Cell(21, 10, 5), at(tiles, 21));
        assertEquals(new Tile.Cell(22, 11, 5), at(tiles, 22));
        assertEquals(new Tile.Cell(23, 12, 5), at(tiles, 23));
        assertEquals(new Tile.Filler(20), at(tiles, 20), "the window column beside the content is a filler");
        long cells = tiles.stream().filter(t -> t instanceof Tile.Cell).count();
        assertEquals(3, cells, "no cell is shown outside the content");
        for (int slot : new int[] {47, 48, 50, 51}) {
            assertInstanceOf(Tile.Edge.class, at(tiles, slot), "content that fits cannot be panned, slot " + slot);
        }
    }

    @Test
    void oneCellWindowStillCoversItsSmallerChest() {
        List<Tile> tiles = PanvasPlan.of(new Viewport(1, 1, 0, 0), CONTENT, 2, true);

        assertEquals(18, tiles.size(), "one window row plus the dock, two rows");
        assertEquals(new Tile.Cell(0, 0, 0), at(tiles, 0));
        assertEquals(new Tile.Fixed(9, Chrome.BACK), at(tiles, 9), "the dock starts at row 1");
        assertEquals(new Tile.Fixed(17, Chrome.CLOSE), at(tiles, 17));
        assertEquals(new Tile.Pan(15, Direction.RIGHT, new Viewport(1, 1, 2, 0), new Viewport(1, 1, 1, 0)),
                at(tiles, 15), "a one-cell window pans by its step and by one page of one column");
    }

    @Test
    void rejectsStepsOutsideOneToNine() {
        assertThrows(IllegalArgumentException.class, () -> PanvasPlan.of(new Viewport(9, 5, 0, 0), CONTENT, 0, false));
        assertThrows(IllegalArgumentException.class, () -> PanvasPlan.of(new Viewport(9, 5, 0, 0), CONTENT, 10, false));
    }

    /**
     * Randomised sweep over window sizes, origins, content sizes (including empty and narrower-than-window content)
     * and steps. Every case must cover every menu slot exactly once and agree with {@link Viewport}.
     */
    @Test
    void everyCaseCoversEverySlotOnceAndAgreesWithTheViewport() {
        Random random = new Random(20261226L);
        for (int trial = 0; trial < 4000; trial++) {
            int columns = 1 + random.nextInt(Viewport.MAX_COLUMNS);
            int rows = 1 + random.nextInt(Viewport.MAX_ROWS);
            int width = random.nextInt(30);
            int height = random.nextInt(20);
            int minX = random.nextInt(61) - 30;
            int minY = random.nextInt(61) - 30;
            Bounds content = Bounds.of(minX, minY, minX + width - 1, minY + height - 1);
            int originX = random.nextInt(121) - 60;
            int originY = random.nextInt(121) - 60;
            int step = 1 + random.nextInt(Viewport.MAX_COLUMNS);
            boolean hasBack = random.nextBoolean();

            Viewport requested = new Viewport(columns, rows, originX, originY);
            Viewport shown = requested.clamped(content);
            List<Tile> tiles = PanvasPlan.of(requested, content, step, hasBack);

            String where = "trial " + trial + " window " + columns + "x" + rows + " content " + content
                    + " origin " + originX + "," + originY + " step " + step;
            assertEquals((rows + 1) * PanvasPlan.COLUMNS, tiles.size(), where);
            int expectedCells = 0;
            for (int row = 0; row < rows; row++) {
                for (int col = 0; col < columns; col++) {
                    if (content.contains(shown.originX() + col, shown.originY() + row)) {
                        expectedCells++;
                    }
                }
            }
            long cells = 0;
            for (int slot = 0; slot < tiles.size(); slot++) {
                Tile tile = tiles.get(slot);
                assertEquals(slot, tile.slot(), where + " slot " + slot);
                switch (tile) {
                    case Tile.Cell cell -> {
                        cells++;
                        assertTrue(content.contains(cell.x(), cell.y()), where);
                        assertTrue(shown.shows(cell.x(), cell.y()), where);
                        assertEquals(slot, shown.slotOf(cell.x(), cell.y()), where);
                    }
                    case Tile.Pan pan -> {
                        assertTrue(shown.canMove(pan.direction(), content), where + " " + pan);
                        assertEquals(shown.moved(pan.direction(), step, content), pan.step(), where);
                        assertEquals(shown.paged(pan.direction(), content), pan.page(), where);
                        assertEquals(pan.step().clamped(content), pan.step(), where);
                        assertEquals(pan.page().clamped(content), pan.page(), where);
                    }
                    case Tile.Edge edge -> assertFalse(shown.canMove(edge.direction(), content), where + " " + edge);
                    case Tile.Fixed fixed -> {
                        if (fixed.chrome() == Chrome.NOTICE) {
                            assertTrue(content.isEmpty(), where);
                        }
                        if (fixed.chrome() == Chrome.BACK) {
                            assertTrue(hasBack, where);
                        }
                    }
                    case Tile.Filler filler -> {
                        // a slot with nothing in it
                    }
                }
            }
            assertEquals(expectedCells, cells, where + " cells shown");
            int backSlot = rows * PanvasPlan.COLUMNS;
            if (hasBack) {
                assertEquals(new Tile.Fixed(backSlot, Chrome.BACK), tiles.get(backSlot), where + " back");
            } else {
                assertInstanceOf(Tile.Filler.class, tiles.get(backSlot), where + " no back");
            }
        }
    }
}

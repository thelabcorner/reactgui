package dev.reactgui.panvas;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewportTest {

    /** Canvas content 21 columns by 11 rows, larger than the 9x5 window in both directions. */
    private static final Bounds CONTENT = Bounds.of(0, 0, 20, 10);

    @Test
    void rejectsSizesOutsideAChest() {
        assertThrows(IllegalArgumentException.class, () -> new Viewport(0, 5, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Viewport(10, 5, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Viewport(9, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Viewport(9, 6, 0, 0));
    }

    @Test
    void acceptsEverySizeInsideTheLimits() {
        new Viewport(1, 1, 0, 0);
        new Viewport(9, 5, 0, 0);
        new Viewport(4, 3, -7, 12);
    }

    @Test
    void clampsOriginAtLowEdge() {
        Viewport view = new Viewport(9, 5, -5, -3).clamped(CONTENT);
        assertEquals(0, view.originX());
        assertEquals(0, view.originY());
    }

    @Test
    void clampsOriginAtHighEdge() {
        Viewport view = new Viewport(9, 5, 100, 100).clamped(CONTENT);
        assertEquals(12, view.originX(), "last full window column is maxX: 20 - 9 + 1");
        assertEquals(6, view.originY(), "last full window row is maxY: 10 - 5 + 1");
        assertEquals(20, view.lastX());
        assertEquals(10, view.lastY());
    }

    @Test
    void keepsAnOriginThatIsAlreadyInRange() {
        Viewport view = new Viewport(9, 5, 4, 3);
        assertSame(view, view.clamped(CONTENT));
    }

    @Test
    void emptyContentLeavesViewUnchanged() {
        Viewport view = new Viewport(9, 5, 100, -100);
        assertSame(view, view.clamped(Bounds.EMPTY));
    }

    @Test
    void centresContentNarrowerThanTheWindow() {
        // Three columns (10..12) inside nine: 9 - 3 = 6, half is 3, so the origin is 10 - 3 = 7.
        // The content then sits on window columns 3..5, which is centred on column 4.
        Bounds narrow = Bounds.of(10, 5, 12, 5);
        Viewport view = new Viewport(9, 5, 0, 0).clamped(narrow);
        assertEquals(7, view.originX());
        assertEquals(10, view.originX() + 3);
        assertEquals(12, view.originX() + 5);
        assertEquals(11, view.originX() + 4, "centre of the window is the middle content column");
    }

    @Test
    void centresEvenWidthContentWithFloorDivision() {
        // Two columns (10..11): 9 - 2 = 7, floor half is 3, so the origin is 7.
        Viewport view = new Viewport(9, 5, 0, 0).clamped(Bounds.of(10, 5, 11, 5));
        assertEquals(7, view.originX());
    }

    @Test
    void centresContentShorterThanTheWindow() {
        // One row (y=5) inside five: 5 - 1 = 4, half is 2, so the origin is 3.
        Viewport view = new Viewport(9, 5, 0, 0).clamped(Bounds.of(0, 5, 20, 5));
        assertEquals(3, view.originY());
        assertEquals(5, view.originY() + 2, "the content row is the centre row of the window");
    }

    @Test
    void centeredOnPutsTheCentreOnTheCell() {
        Viewport view = new Viewport(9, 5, 0, 0).centeredOn(50, 50, Bounds.of(0, 0, 100, 100));
        assertEquals(46, view.originX());
        assertEquals(48, view.originY());
        assertEquals(22, view.slotOf(50, 50), "centre of a 9x5 window is row 2, column 4");
    }

    @Test
    void centeredOnClampsNearTheEdges() {
        Bounds big = Bounds.of(0, 0, 100, 100);
        Viewport low = new Viewport(9, 5, 0, 0).centeredOn(0, 0, big);
        assertEquals(0, low.originX());
        assertEquals(0, low.originY());

        Viewport high = new Viewport(9, 5, 0, 0).centeredOn(100, 100, big);
        assertEquals(92, high.originX());
        assertEquals(96, high.originY());
    }

    @Test
    void movesOneDirectionAtATime() {
        Viewport start = new Viewport(9, 5, 0, 0).clamped(CONTENT);
        assertEquals(2, start.moved(Direction.RIGHT, 2, CONTENT).originX());
        assertEquals(0, start.moved(Direction.RIGHT, 2, CONTENT).originY());
        assertEquals(2, start.moved(Direction.DOWN, 2, CONTENT).originY());
        assertEquals(0, start.moved(Direction.DOWN, 2, CONTENT).originX());
    }

    @Test
    void movesBackTowardTheStart() {
        Viewport middle = new Viewport(9, 5, 6, 3);
        Viewport left = middle.moved(Direction.LEFT, 2, CONTENT);
        Viewport up = middle.moved(Direction.UP, 2, CONTENT);
        assertEquals(4, left.originX());
        assertEquals(3, left.originY());
        assertEquals(6, up.originX());
        assertEquals(1, up.originY());
    }

    @Test
    void pagedMovesOneWholeWindowAndClampsAtTheEdge() {
        Viewport start = new Viewport(9, 5, 0, 0);
        assertEquals(9, start.paged(Direction.RIGHT, CONTENT).originX());
        assertEquals(5, start.paged(Direction.DOWN, CONTENT).originY());
        assertEquals(12, start.paged(Direction.RIGHT, CONTENT).paged(Direction.RIGHT, CONTENT).originX(),
                "a second page stops at the last full window");
        assertEquals(0, start.paged(Direction.LEFT, CONTENT).originX(), "a page left of the start stays at the start");
        assertEquals(0, start.paged(Direction.UP, CONTENT).originY());
    }

    @Test
    void pagedUsesColumnsAcrossAndRowsDown() {
        Viewport narrow = new Viewport(3, 2, 5, 5);
        assertEquals(8, narrow.paged(Direction.RIGHT, CONTENT).originX(), "three columns across");
        assertEquals(5, narrow.paged(Direction.RIGHT, CONTENT).originY());
        assertEquals(7, narrow.paged(Direction.DOWN, CONTENT).originY(), "two rows down");
        assertEquals(5, narrow.paged(Direction.DOWN, CONTENT).originX());
    }

    @Test
    void movementStopsAtTheEdgeInsteadOfPassingIt() {
        Viewport nearRight = new Viewport(9, 5, 10, 0).clamped(CONTENT);
        Viewport moved = nearRight.moved(Direction.RIGHT, 5, CONTENT);
        assertEquals(12, moved.originX());
        assertEquals(12, moved.moved(Direction.RIGHT, 1, CONTENT).originX());
    }

    @Test
    void canMoveIsFalseAtEachEdgeInTheEdgeDirection() {
        Viewport topLeft = new Viewport(9, 5, 0, 0);
        assertFalse(topLeft.canMove(Direction.LEFT, CONTENT));
        assertFalse(topLeft.canMove(Direction.UP, CONTENT));
        assertTrue(topLeft.canMove(Direction.RIGHT, CONTENT));
        assertTrue(topLeft.canMove(Direction.DOWN, CONTENT));

        Viewport bottomRight = new Viewport(9, 5, 12, 6);
        assertFalse(bottomRight.canMove(Direction.RIGHT, CONTENT));
        assertFalse(bottomRight.canMove(Direction.DOWN, CONTENT));
        assertTrue(bottomRight.canMove(Direction.LEFT, CONTENT));
        assertTrue(bottomRight.canMove(Direction.UP, CONTENT));
    }

    @Test
    void canMoveIsFalseWhenTheContentFitsInTheWindow() {
        Bounds narrow = Bounds.of(10, 5, 12, 5);
        Viewport view = new Viewport(9, 5, 0, 0).clamped(narrow);
        for (Direction d : Direction.values()) {
            assertFalse(view.canMove(d, narrow), d + " should be dimmed when the content fits");
        }
    }

    @Test
    void canMoveIsFalseForEmptyContent() {
        Viewport view = new Viewport(9, 5, 0, 0);
        for (Direction d : Direction.values()) {
            assertFalse(view.canMove(d, Bounds.EMPTY), d + " should not pan over nothing");
        }
    }

    @Test
    void showsIncludesTheBoundaryCellsOnly() {
        Viewport view = new Viewport(9, 5, 2, 3);
        assertTrue(view.shows(2, 3), "top-left");
        assertTrue(view.shows(10, 7), "bottom-right");
        assertFalse(view.shows(1, 3), "one column left");
        assertFalse(view.shows(11, 3), "one column right");
        assertFalse(view.shows(2, 2), "one row up");
        assertFalse(view.shows(2, 8), "one row down");
        assertFalse(view.shows(10, 8));
    }

    @Test
    void slotOfMapsRowAndColumnToAChestSlot() {
        Viewport view = new Viewport(9, 5, 2, 3);
        assertEquals(0, view.slotOf(2, 3));
        assertEquals(8, view.slotOf(10, 3));
        assertEquals(36, view.slotOf(2, 7));
        assertEquals(44, view.slotOf(10, 7));
        assertEquals(22, view.slotOf(6, 5));
    }

    @Test
    void slotOfIsMinusOneOutsideTheWindow() {
        Viewport view = new Viewport(9, 5, 2, 3);
        assertEquals(-1, view.slotOf(11, 3));
        assertEquals(-1, view.slotOf(2, 2));
        assertEquals(-1, view.slotOf(1, 3));
        assertEquals(-1, view.slotOf(2, 8));
    }

    @Test
    void slotStrideStaysNineForANarrowWindow() {
        Viewport view = new Viewport(3, 2, 5, 5);
        assertEquals(11, view.slotOf(7, 6), "second row, third column");
        assertEquals(9, view.slotOf(5, 6));
        assertEquals(-1, view.slotOf(8, 5), "a column past the three shown");
    }

    @Test
    void lastCellsAreOriginPlusSizeMinusOne() {
        Viewport view = new Viewport(9, 5, 2, 3);
        assertEquals(10, view.lastX());
        assertEquals(7, view.lastY());
        Viewport one = new Viewport(1, 1, 4, 4);
        assertEquals(4, one.lastX());
        assertEquals(4, one.lastY());
    }
}

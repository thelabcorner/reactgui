package dev.reactgui.panvas;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BoundsTest {

    @Test
    void emptyHasNoWidthOrHeight() {
        assertTrue(Bounds.EMPTY.isEmpty());
        assertEquals(0, Bounds.EMPTY.width());
        assertEquals(0, Bounds.EMPTY.height());
    }

    @Test
    void pointIsOneCell() {
        Bounds point = Bounds.point(-3, 7);
        assertFalse(point.isEmpty());
        assertEquals(1, point.width());
        assertEquals(1, point.height());
        assertEquals(new Bounds(-3, 7, -3, 7), point);
    }

    @Test
    void sizeIsInclusiveOfBothEnds() {
        Bounds box = Bounds.of(0, 0, 2, 4);
        assertFalse(box.isEmpty());
        assertEquals(3, box.width());
        assertEquals(5, box.height());
        Bounds negative = Bounds.of(-3, -2, -1, 0);
        assertEquals(3, negative.width());
        assertEquals(3, negative.height());
    }

    @Test
    void invertedAxisMakesTheRectangleEmpty() {
        Bounds backwardX = Bounds.of(5, 0, 4, 0);
        assertTrue(backwardX.isEmpty());
        assertEquals(0, backwardX.width());
        assertEquals(0, backwardX.height());

        Bounds backwardY = Bounds.of(0, 5, 0, 4);
        assertTrue(backwardY.isEmpty());
        assertEquals(0, backwardY.width());
        assertEquals(0, backwardY.height());
    }

    @Test
    void recordsCompareByValue() {
        assertEquals(Bounds.of(1, 2, 3, 4), new Bounds(1, 2, 3, 4));
    }

    @Test
    void containsIncludesEveryEdgeCellAndNothingOutside() {
        Bounds box = Bounds.of(2, 3, 4, 5);
        assertTrue(box.contains(2, 3), "top-left corner");
        assertTrue(box.contains(4, 5), "bottom-right corner");
        assertTrue(box.contains(3, 4), "interior");
        assertFalse(box.contains(1, 4), "one column left");
        assertFalse(box.contains(5, 4), "one column right");
        assertFalse(box.contains(3, 2), "one row above");
        assertFalse(box.contains(3, 6), "one row below");
    }

    @Test
    void emptyBoundsContainNothing() {
        assertFalse(Bounds.EMPTY.contains(0, 0));
        assertFalse(Bounds.of(0, 5, 0, 4).contains(0, 4));
    }

    @Test
    void directionsStepOneCellOnTheirAxis() {
        assertEquals(0, Direction.UP.dx);
        assertEquals(-1, Direction.UP.dy);
        assertEquals(0, Direction.DOWN.dx);
        assertEquals(1, Direction.DOWN.dy);
        assertEquals(-1, Direction.LEFT.dx);
        assertEquals(0, Direction.LEFT.dy);
        assertEquals(1, Direction.RIGHT.dx);
        assertEquals(0, Direction.RIGHT.dy);
    }
}

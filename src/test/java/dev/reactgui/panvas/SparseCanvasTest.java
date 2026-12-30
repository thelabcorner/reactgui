package dev.reactgui.panvas;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SparseCanvasTest {

    @Test
    void emptyBuilderGivesEmptyBoundsAndNoCells() {
        Canvas<String> canvas = SparseCanvas.<String>builder().build();
        assertEquals(Bounds.EMPTY, canvas.bounds());
        assertNull(canvas.at(0, 0));
    }

    @Test
    void boundsAreTheBoxAroundEveryCell() {
        Canvas<String> canvas = SparseCanvas.<String>builder()
                .put(3, -2, "a")
                .put(-1, 5, "b")
                .put(7, 1, "c")
                .build();
        assertEquals(Bounds.of(-1, -2, 7, 5), canvas.bounds());
        assertEquals("a", canvas.at(3, -2));
        assertEquals("b", canvas.at(-1, 5));
        assertEquals("c", canvas.at(7, 1));
    }

    @Test
    void explicitBoundsOverrideTheCellBox() {
        Canvas<String> canvas = SparseCanvas.<String>builder()
                .put(1, 1, "x")
                .bounds(Bounds.of(0, 0, 10, 10))
                .build();
        assertEquals(Bounds.of(0, 0, 10, 10), canvas.bounds());
    }

    @Test
    void explicitBoundsApplyEvenWithoutCells() {
        Canvas<String> canvas = SparseCanvas.<String>builder().bounds(Bounds.of(0, 0, 3, 3)).build();
        assertEquals(Bounds.of(0, 0, 3, 3), canvas.bounds());
        assertNull(canvas.at(1, 1));
    }

    @Test
    void explicitBoundsCannotBeNull() {
        assertThrows(NullPointerException.class, () -> SparseCanvas.<String>builder().bounds(null));
    }

    @Test
    void nullValueIsIgnored() {
        Canvas<String> canvas = SparseCanvas.<String>builder().put(2, 2, null).build();
        assertNull(canvas.at(2, 2));
        assertEquals(Bounds.EMPTY, canvas.bounds(), "a null put adds no cell to the bounds");
    }

    @Test
    void nullPutLeavesAnEarlierValueInPlace() {
        Canvas<String> canvas = SparseCanvas.<String>builder().put(2, 2, "x").put(2, 2, null).build();
        assertEquals("x", canvas.at(2, 2));
    }

    @Test
    void emptyCellsReadAsNull() {
        Canvas<String> canvas = SparseCanvas.<String>builder().put(0, 0, "a").build();
        assertNull(canvas.at(1, 0));
        assertNull(canvas.at(0, 1));
        assertNull(canvas.at(1_000_000, -1_000_000));
    }

    @Test
    void laterPutReplacesTheValue() {
        Canvas<String> canvas = SparseCanvas.<String>builder().put(0, 0, "a").put(0, 0, "b").build();
        assertEquals("b", canvas.at(0, 0));
    }

    @Test
    void builtCanvasDoesNotSeeLaterChanges() {
        SparseCanvas.Builder<String> builder = SparseCanvas.builder();
        builder.put(0, 0, "a");
        Canvas<String> built = builder.build();
        builder.put(1, 1, "z");
        assertNull(built.at(1, 1));
        assertEquals(Bounds.point(0, 0), built.bounds());
    }

    @Test
    void negativeCoordinatesAreCells() {
        Canvas<String> canvas = SparseCanvas.<String>builder().put(-4, -9, "neg").build();
        assertEquals("neg", canvas.at(-4, -9));
        assertNull(canvas.at(4, 9));
    }
}

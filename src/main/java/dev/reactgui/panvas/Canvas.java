package dev.reactgui.panvas;

/**
 * A large grid of cells that a {@link PanvasAdapter} shows through its window.
 *
 * <p>Implementations must make {@link #at} O(1). The view calls {@code at} once per visible slot each time a panvas is
 * opened, so a slow lookup costs a slow click. Cells are addressed by integer coordinates, and may be negative.
 *
 * @param <T> the value stored in each cell
 */
public interface Canvas<T> {

    /** The area that holds cells. An empty rectangle means the canvas has nothing to show. */
    Bounds bounds();

    /** The value at a cell, or null for an empty cell. */
    T at(int x, int y);
}

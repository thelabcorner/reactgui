package dev.reactgui.panvas;

/**
 * An inclusive rectangle of canvas cells, from ({@code minX}, {@code minY}) to ({@code maxX}, {@code maxY}).
 *
 * <p>A rectangle whose maximum is below its minimum on either axis is empty. {@link #EMPTY} is the canonical empty
 * rectangle. The factory methods do not normalise their arguments.
 */
public record Bounds(int minX, int minY, int maxX, int maxY) {

    /** The rectangle with no cells. */
    public static final Bounds EMPTY = new Bounds(0, 0, -1, -1);

    /** A rectangle with the given inclusive corners. */
    public static Bounds of(int minX, int minY, int maxX, int maxY) {
        return new Bounds(minX, minY, maxX, maxY);
    }

    /** A rectangle covering one cell. */
    public static Bounds point(int x, int y) {
        return new Bounds(x, y, x, y);
    }

    /** True when the rectangle holds no cells. */
    public boolean isEmpty() {
        return maxX < minX || maxY < minY;
    }

    /** True when the cell ({@code x}, {@code y}) lies inside the rectangle. Always false for an empty rectangle. */
    public boolean contains(int x, int y) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY;
    }

    /** Number of columns, or 0 when empty. */
    public int width() {
        return isEmpty() ? 0 : maxX - minX + 1;
    }

    /** Number of rows, or 0 when empty. */
    public int height() {
        return isEmpty() ? 0 : maxY - minY + 1;
    }
}

package dev.reactgui.panvas;

/**
 * The window onto a canvas: a block of {@code columns} by {@code rows} cells whose top-left cell is ({@code originX},
 * {@code originY}). It is a value, so panning returns a new viewport and never changes this one.
 *
 * <p>A chest shows at most nine columns by five rows of cells, so the size is limited to that.
 *
 * @param columns the window width, from 1 to 9
 * @param rows the window height, from 1 to 5
 * @param originX canvas x of the left column
 * @param originY canvas y of the top row
 */
public record Viewport(int columns, int rows, int originX, int originY) {

    /** Largest window width, the nine columns of a chest. */
    public static final int MAX_COLUMNS = 9;
    /** Largest window height, the five rows above a chest's dock row. */
    public static final int MAX_ROWS = 5;

    public Viewport {
        if (columns < 1 || columns > MAX_COLUMNS) {
            throw new IllegalArgumentException("a viewport is 1 to " + MAX_COLUMNS + " columns wide, not " + columns);
        }
        if (rows < 1 || rows > MAX_ROWS) {
            throw new IllegalArgumentException("a viewport is 1 to " + MAX_ROWS + " rows high, not " + rows);
        }
    }

    /**
     * This view moved so that it stays inside the content. Content narrower or shorter than the window is centred in
     * it. Empty content returns this view.
     */
    public Viewport clamped(Bounds content) {
        if (content.isEmpty()) {
            return this;
        }
        int x = clampAxis(originX, content.minX(), content.maxX(), columns, content.width());
        int y = clampAxis(originY, content.minY(), content.maxY(), rows, content.height());
        return x == originX && y == originY ? this : new Viewport(columns, rows, x, y);
    }

    /** A view of this size with its centre on ({@code x}, {@code y}), clamped to the content. */
    public Viewport centeredOn(int x, int y, Bounds content) {
        return new Viewport(columns, rows, x - (columns - 1) / 2, y - (rows - 1) / 2).clamped(content);
    }

    /** This view moved {@code cells} cells in direction {@code d}, clamped to the content. */
    public Viewport moved(Direction d, int cells, Bounds content) {
        return new Viewport(columns, rows, originX + cells * d.dx, originY + cells * d.dy).clamped(content);
    }

    /**
     * This view moved by one whole window in direction {@code d}: {@code columns} cells sideways, or {@code rows} cells
     * up or down. Clamped to the content like {@link #moved}.
     */
    public Viewport paged(Direction d, Bounds content) {
        int cells = d.dx != 0 ? columns : rows;
        return moved(d, cells, content);
    }

    /**
     * Whether a one-cell move in direction {@code d} changes the origin. Always false for empty content, because a
     * view cannot be panned over nothing.
     */
    public boolean canMove(Direction d, Bounds content) {
        if (content.isEmpty()) {
            return false;
        }
        Viewport next = moved(d, 1, content);
        return next.originX != originX || next.originY != originY;
    }

    /** Whether the canvas cell ({@code x}, {@code y}) lies inside this window. */
    public boolean shows(int x, int y) {
        return x >= originX && x <= lastX() && y >= originY && y <= lastY();
    }

    /**
     * The chest slot that shows canvas cell ({@code x}, {@code y}), as {@code row * 9 + column}, or -1 when the window
     * does not show it.
     */
    public int slotOf(int x, int y) {
        if (!shows(x, y)) {
            return -1;
        }
        return (y - originY) * 9 + (x - originX);
    }

    /** Canvas x of the rightmost column. */
    public int lastX() {
        return originX + columns - 1;
    }

    /** Canvas y of the bottom row. */
    public int lastY() {
        return originY + rows - 1;
    }

    private static int clampAxis(int origin, int min, int max, int size, int contentSize) {
        if (contentSize <= size) {
            return min - Math.floorDiv(size - contentSize, 2);
        }
        return Math.clamp(origin, min, max - size + 1);
    }
}

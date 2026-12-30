package dev.reactgui.panvas;

/**
 * One of the four pan directions. {@link #dx} and {@link #dy} are the change in canvas coordinates for one cell, so
 * moving {@link #RIGHT} increases x and moving {@link #DOWN} increases y.
 */
public enum Direction {
    UP(0, -1),
    DOWN(0, 1),
    LEFT(-1, 0),
    RIGHT(1, 0);

    /** Change in canvas x for one cell in this direction. */
    public final int dx;
    /** Change in canvas y for one cell in this direction. */
    public final int dy;

    Direction(int dx, int dy) {
        this.dx = dx;
        this.dy = dy;
    }
}

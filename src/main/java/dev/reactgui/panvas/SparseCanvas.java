package dev.reactgui.panvas;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * An immutable {@link Canvas} that stores only the cells it was given. Every other cell is empty.
 *
 * <p>Build one with {@link #builder()}. The built canvas copies its cells, so later changes to the builder do not reach
 * it.
 *
 * @param <T> the value stored in each cell
 */
public final class SparseCanvas<T> implements Canvas<T> {

    private final Map<Point, T> cells;
    private final Bounds bounds;

    private SparseCanvas(Map<Point, T> cells, Bounds bounds) {
        this.cells = cells;
        this.bounds = bounds;
    }

    /** A new builder with no cells. */
    public static <T> Builder<T> builder() {
        return new Builder<>();
    }

    @Override
    public Bounds bounds() {
        return bounds;
    }

    @Override
    public T at(int x, int y) {
        return cells.get(new Point(x, y));
    }

    private record Point(int x, int y) {
    }

    /** Collects cells, then builds an immutable {@link SparseCanvas}. Not thread-safe. */
    public static final class Builder<T> {

        private final Map<Point, T> cells = new HashMap<>();
        private Bounds explicitBounds;

        private Builder() {
        }

        /** Stores a value in a cell, replacing any earlier value there. A null value is ignored. */
        public Builder<T> put(int x, int y, T value) {
            if (value != null) {
                cells.put(new Point(x, y), value);
            }
            return this;
        }

        /** Overrides the canvas bounds. Without this, the bounds are the box around every stored cell. */
        public Builder<T> bounds(Bounds explicit) {
            this.explicitBounds = Objects.requireNonNull(explicit, "explicit bounds");
            return this;
        }

        /** Builds the canvas. Later calls to this builder do not change a canvas already built. */
        public SparseCanvas<T> build() {
            Map<Point, T> copy = Map.copyOf(cells);
            return new SparseCanvas<>(copy, explicitBounds != null ? explicitBounds : boundsOf(copy.keySet()));
        }

        private static Bounds boundsOf(Iterable<Point> points) {
            boolean any = false;
            int minX = 0;
            int minY = 0;
            int maxX = 0;
            int maxY = 0;
            for (Point p : points) {
                if (!any) {
                    minX = maxX = p.x();
                    minY = maxY = p.y();
                    any = true;
                } else {
                    minX = Math.min(minX, p.x());
                    maxX = Math.max(maxX, p.x());
                    minY = Math.min(minY, p.y());
                    maxY = Math.max(maxY, p.y());
                }
            }
            return any ? Bounds.of(minX, minY, maxX, maxY) : Bounds.EMPTY;
        }
    }
}

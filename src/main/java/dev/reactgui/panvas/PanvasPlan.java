package dev.reactgui.panvas;

import java.util.List;

/**
 * The layout of one panvas window as plain data: which chest slot shows which canvas cell, which slot is a pan button
 * and where each click leads, and what the dock row holds. It uses no Bukkit types, so the rules are tested without a
 * server, and {@link PanvasAdapter} only turns each tile into an item and an action.
 *
 * <h2>Slots</h2>
 * <p>The window is rows {@code 0} to {@code rows - 1} of a chest, at most nine columns by five rows. The dock is the row
 * below it, at row {@code rows}, and always has nine columns: 0 Back (or filler), 1 filler, 2 Left, 3 Up, 4 Info,
 * 5 Down, 6 Right, 7 Home, 8 Close. A window narrower than nine columns leaves the rest of its rows as fillers. The
 * plan covers every slot of the menu exactly once.
 */
public final class PanvasPlan {

    /** Columns in a chest, which every row of the window and the dock uses. */
    public static final int COLUMNS = 9;

    private PanvasPlan() {
    }

    /** Fixed controls in the dock or in the window. */
    public enum Chrome { INFO, BACK, HOME, CLOSE, NOTICE }

    /** What one chest slot shows and does. */
    public sealed interface Tile {

        /** The chest slot this tile occupies, as {@code row * 9 + column}. */
        int slot();

        /** A canvas cell. Its value comes from the canvas; a null value leaves the slot as a filler. */
        record Cell(int slot, int x, int y) implements Tile {
        }

        /**
         * A pan button. {@code step} is the view after a short move (left click) and {@code page} the view after a
         * whole-window move (shift-click). Both are clamped to the content.
         */
        record Pan(int slot, Direction direction, Viewport step, Viewport page) implements Tile {
        }

        /** A pan button that cannot move the view any further in its direction. It shows, and does nothing. */
        record Edge(int slot, Direction direction) implements Tile {
        }

        /** A dock or window control. */
        record Fixed(int slot, Chrome chrome) implements Tile {
        }

        /** A slot with nothing to show. */
        record Filler(int slot) implements Tile {
        }
    }

    /**
     * The tiles for one window.
     *
     * @param requested the window size and origin wanted; it is clamped to {@code content} first
     * @param content the canvas cells that exist
     * @param step cells one left click moves the view, from 1 to nine
     * @param hasBack whether the Back button is shown; otherwise its slot is a filler
     * @return one tile per slot of the menu, ordered by slot, with no slot missing or repeated
     */
    public static List<Tile> of(Viewport requested, Bounds content, int step, boolean hasBack) {
        if (step < 1 || step > COLUMNS) {
            throw new IllegalArgumentException("a pan step is 1 to " + COLUMNS + " cells, not " + step);
        }
        Viewport view = requested.clamped(content);
        int dock = view.rows() * COLUMNS;
        Tile[] tiles = new Tile[dock + COLUMNS];

        for (int row = 0; row < view.rows(); row++) {
            for (int col = 0; col < COLUMNS; col++) {
                int slot = row * COLUMNS + col;
                if (col < view.columns()) {
                    int x = view.originX() + col;
                    int y = view.originY() + row;
                    tiles[slot] = content.contains(x, y) ? new Tile.Cell(slot, x, y) : new Tile.Filler(slot);
                } else {
                    tiles[slot] = new Tile.Filler(slot);
                }
            }
        }
        if (content.isEmpty()) {
            int centre = ((view.rows() - 1) / 2) * COLUMNS + (view.columns() - 1) / 2;
            tiles[centre] = new Tile.Fixed(centre, Chrome.NOTICE);
        }

        tiles[dock] = hasBack ? new Tile.Fixed(dock, Chrome.BACK) : new Tile.Filler(dock);
        tiles[dock + 1] = new Tile.Filler(dock + 1);
        tiles[dock + 2] = pan(dock + 2, Direction.LEFT, view, content, step);
        tiles[dock + 3] = pan(dock + 3, Direction.UP, view, content, step);
        tiles[dock + 4] = new Tile.Fixed(dock + 4, Chrome.INFO);
        tiles[dock + 5] = pan(dock + 5, Direction.DOWN, view, content, step);
        tiles[dock + 6] = pan(dock + 6, Direction.RIGHT, view, content, step);
        tiles[dock + 7] = new Tile.Fixed(dock + 7, Chrome.HOME);
        tiles[dock + 8] = new Tile.Fixed(dock + 8, Chrome.CLOSE);

        for (int slot = 0; slot < tiles.length; slot++) {
            if (tiles[slot] == null) {
                tiles[slot] = new Tile.Filler(slot);
            }
        }
        return List.of(tiles);
    }

    private static Tile pan(int slot, Direction d, Viewport view, Bounds content, int step) {
        if (!view.canMove(d, content)) {
            return new Tile.Edge(slot, d);
        }
        return new Tile.Pan(slot, d, view.moved(d, step, content), view.paged(d, content));
    }
}

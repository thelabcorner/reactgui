package dev.reactgui.dx;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ASCII-art layouts (premium Layout, contracts/api-v1 S2). You SEE the screen in the
 * source and slot arithmetic disappears. Row 0 is the header region and the last row
 * is the footer region; {@link #footerStart()} derives canonical footer slots
 * (Back=+0, Prev=+1, Indicator=+4, Next=+7, Close=+8) so users never write slot numbers.
 *
 * <pre>{@code
 * Layout L = Layout.of(
 *     "#########",
 *     "#.......#",
 *     "#.......#",
 *     "B<##i##>X");
 * fill(border, L.slots('#'));
 * L.slot('i');
 * }</pre>
 */
public final class Layout {
    private final List<String> rows;
    private final Map<Character, int[]> slotsByChar;

    private Layout(List<String> rows) {
        this.rows = rows;
        Map<Character, List<Integer>> tmp = new HashMap<>();
        for (int r = 0; r < rows.size(); r++) {
            for (int c = 0; c < 9; c++) {
                tmp.computeIfAbsent(rows.get(r).charAt(c), k -> new ArrayList<>()).add(r * 9 + c);
            }
        }
        Map<Character, int[]> out = new HashMap<>();
        tmp.forEach((k, v) -> out.put(k, v.stream().mapToInt(Integer::intValue).toArray()));
        this.slotsByChar = out;
    }

    public static Layout of(String... rowPatterns) {
        if (rowPatterns.length < 1 || rowPatterns.length > 6) {
            throw new IllegalArgumentException("1..6 rows, got " + rowPatterns.length);
        }
        for (String row : rowPatterns) {
            if (row == null || row.length() != 9) {
                throw new IllegalArgumentException("row must be 9 chars: '" + row + "'");
            }
        }
        return new Layout(List.copyOf(Arrays.asList(rowPatterns)));
    }

    public int rows() { return rows.size(); }
    public int size() { return rows.size() * 9; }
    public List<String> patterns() { return rows; }

    /** All slots marked with {@code c}, in reading order. */
    public int[] slots(char c) { return slotsByChar.getOrDefault(c, new int[0]); }

    /** The single slot marked with {@code c}; throws if not exactly one. */
    public int slot(char c) {
        int[] s = slots(c);
        if (s.length != 1) throw new IllegalStateException("'" + c + "' appears " + s.length + " times, expected 1");
        return s[0];
    }

    /** Header region: row 0 slots. */
    public int[] headerSlots() { return range(0); }

    /** Footer region: last row slots. Canonical footer anchors derive from its start. */
    public int[] footerSlots() { return range(rows.size() - 1); }

    /** Content region: every row strictly between header and footer. */
    public int[] contentSlots() {
        List<Integer> out = new ArrayList<>();
        for (int r = 1; r < rows.size() - 1; r++) for (int s : range(r)) out.add(s);
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    public int footerStart() { return (rows.size() - 1) * 9; }
    public int slot(int row, int col) { return row * 9 + col; }

    private int[] range(int row) {
        int[] out = new int[9];
        for (int i = 0; i < 9; i++) out[i] = row * 9 + i;
        return out;
    }
}

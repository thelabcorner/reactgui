package dev.reactgui.example;

import java.util.List;

/**
 * Pure pager (premium Pager/CursorPager semantics): page size comes from the layout
 * content region, pages clamp when the list shrinks, slicing is an O(1) subList view.
 */
public record Pager(int totalItems, int pageSize, int page) {

    public Pager {
        if (pageSize < 1) throw new IllegalArgumentException("pageSize >= 1");
        totalItems = Math.max(0, totalItems);
        page = Math.max(0, Math.min(page, Math.max(0, pageCount(totalItems, pageSize) - 1)));
    }

    public static int pageCount(int totalItems, int pageSize) {
        return Math.max(1, (int) Math.ceil(Math.max(0, totalItems) / (double) pageSize));
    }

    public Pager(int pageSize, int page, List<?> rows) {
        this(rows.size(), pageSize, page);
    }

    public int pageCount() { return pageCount(totalItems, pageSize); }
    public boolean hasPrev() { return page > 0; }
    public boolean hasNext() { return page < pageCount() - 1; }
    public boolean isEmpty() { return totalItems == 0; }

    public Pager withPage(int newPage) { return new Pager(totalItems, pageSize, newPage); }
    public Pager withTotal(int newTotal) { return new Pager(newTotal, pageSize, page); }

    /** O(1) view of the current page (no copy). */
    public <T> List<T> slice(List<T> rows) {
        if (rows.isEmpty()) return List.of();
        int from = page * pageSize;
        if (from >= rows.size()) return List.of();
        return rows.subList(from, Math.min(from + pageSize, rows.size()));
    }

    public int jump(int delta) {
        return Math.max(0, Math.min(pageCount() - 1, page + delta));
    }
}

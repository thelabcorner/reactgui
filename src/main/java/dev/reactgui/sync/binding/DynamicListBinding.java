package dev.reactgui.sync.binding;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Dynamic-list binding (contracts/api-v1 §3 T5; research/sync §2/§5).
 *
 * <p>Lists are collections of {@link Entry} records keyed by a STABLE logical key
 * (entity id — never position). A page window is pinned by
 * {@code (windowStartCursor, collectionRev)}: concurrent inserts before the
 * cursor do not shift, duplicate or skip page contents (keyset paging).
 *
 * <p>Patching is by key, not by index: {@link #diff(List, List)} emits
 * {@link Remove} (key gone), {@link Move} (key kept, value equal, slot changed —
 * cheap stack move, no re-render) and {@link Upsert} (key new or value changed —
 * full re-render of that slot). Apply order: removes (descending slot), moves,
 * upserts (ascending slot). Slots are positional in the rendered page; identity
 * is the key.
 */
public final class DynamicListBinding<K, V> {

    public record Entry<K, V>(K key, V value) {
        public Entry {
            Objects.requireNonNull(key, "key");
        }
    }

    public sealed interface PatchOp<K, V> permits Remove, Move, Upsert {
    }

    public record Remove<K, V>(K key, int fromSlot) implements PatchOp<K, V> {
    }

    public record Move<K, V>(K key, int fromSlot, int toSlot) implements PatchOp<K, V> {
    }

    public record Upsert<K, V>(K key, int slot, V value) implements PatchOp<K, V> {
    }

    public record Page<K, V>(List<Entry<K, V>> entries, long collectionRev) {
    }

    private final Comparator<K> keyComparator;
    private final int limit;
    private List<Entry<K, V>> rendered = List.of();
    private K windowStartCursor; // exclusive lower bound of the pinned window; null = from start
    private long pinnedRev = -1;

    public DynamicListBinding(Comparator<K> keyComparator, int limit) {
        this.keyComparator = Objects.requireNonNull(keyComparator, "keyComparator");
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        this.limit = limit;
    }

    /** First window from {@code cursorExclusive} (null = collection start); pins (cursor, rev). */
    public Page<K, V> initialPage(List<Entry<K, V>> sortedByKey, K cursorExclusive, long collectionRev) {
        windowStartCursor = cursorExclusive;
        return renderWindow(sortedByKey, collectionRev);
    }

    /**
     * Advances the pinned window past the currently rendered page, then renders
     * the next window from the latest collection. Returns the new page.
     */
    public Page<K, V> advance(List<Entry<K, V>> sortedByKey, long collectionRev) {
        if (!rendered.isEmpty()) {
            windowStartCursor = rendered.get(rendered.size() - 1).key();
        }
        return renderWindow(sortedByKey, collectionRev);
    }

    /**
     * Re-renders the pinned window from a new collection snapshot and returns the
     * stable-key patch from the previously rendered window. Inserts at/before the
     * window cursor cannot shift the window (no duplicates/skips); inserts inside
     * the window appear as upserts and the tail spills per keyset order.
     */
    public List<PatchOp<K, V>> refresh(List<Entry<K, V>> sortedByKey, long collectionRev) {
        List<Entry<K, V>> previous = rendered;
        renderWindow(sortedByKey, collectionRev);
        return diff(previous, rendered, keyComparator);
    }

    private Page<K, V> renderWindow(List<Entry<K, V>> sortedByKey, long collectionRev) {
        rendered = pageAfter(sortedByKey, windowStartCursor, limit, keyComparator);
        pinnedRev = collectionRev;
        return new Page<>(rendered, collectionRev);
    }

    public List<Entry<K, V>> rendered() {
        return rendered;
    }

    public long pinnedRev() {
        return pinnedRev;
    }

    public K windowStartCursor() {
        return windowStartCursor;
    }

    /**
     * Keyset page: first {@code limit} entries with key strictly after
     * {@code cursorExclusive} (null = from the start), in {@code cmp} order.
     * Works even if the cursor key itself was deleted (comparison is by value).
     */
    public static <K, V> List<Entry<K, V>> pageAfter(List<Entry<K, V>> sortedByKey, K cursorExclusive,
                                                     int limit, Comparator<K> cmp) {
        Objects.requireNonNull(sortedByKey, "sortedByKey");
        Objects.requireNonNull(cmp, "cmp");
        if (limit < 0) {
            throw new IllegalArgumentException("limit must be >= 0");
        }
        requireUniqueKeys(sortedByKey);
        List<Entry<K, V>> out = new ArrayList<>(Math.min(limit, sortedByKey.size()));
        for (Entry<K, V> e : sortedByKey) {
            if (out.size() >= limit) {
                break;
            }
            if (cursorExclusive == null || cmp.compare(e.key(), cursorExclusive) > 0) {
                out.add(e);
            }
        }
        return List.copyOf(out);
    }

    /** Stable-key diff (see class doc for op semantics and apply order). */
    public static <K, V> List<PatchOp<K, V>> diff(List<Entry<K, V>> oldRendered,
                                                  List<Entry<K, V>> newRendered,
                                                  Comparator<K> cmp) {
        Objects.requireNonNull(oldRendered, "oldRendered");
        Objects.requireNonNull(newRendered, "newRendered");
        requireUniqueKeys(oldRendered);
        requireUniqueKeys(newRendered);
        Map<K, Integer> oldSlot = new LinkedHashMap<>();
        Map<K, V> oldValue = new LinkedHashMap<>();
        for (int i = 0; i < oldRendered.size(); i++) {
            oldSlot.put(oldRendered.get(i).key(), i);
            oldValue.put(oldRendered.get(i).key(), oldRendered.get(i).value());
        }
        Set<K> newKeys = new HashSet<>();
        List<PatchOp<K, V>> removes = new ArrayList<>();
        List<PatchOp<K, V>> moves = new ArrayList<>();
        List<PatchOp<K, V>> upserts = new ArrayList<>();
        for (int i = 0; i < newRendered.size(); i++) {
            Entry<K, V> e = newRendered.get(i);
            newKeys.add(e.key());
            Integer from = oldSlot.get(e.key());
            if (from == null || !Objects.equals(oldValue.get(e.key()), e.value())) {
                upserts.add(new Upsert<>(e.key(), i, e.value()));
            } else if (from != i) {
                moves.add(new Move<>(e.key(), from, i));
            }
        }
        for (int i = oldRendered.size() - 1; i >= 0; i--) {
            K key = oldRendered.get(i).key();
            if (!newKeys.contains(key)) {
                removes.add(new Remove<>(key, i));
            }
        }
        List<PatchOp<K, V>> ops = new ArrayList<>(removes.size() + moves.size() + upserts.size());
        ops.addAll(removes);
        ops.addAll(moves);
        ops.addAll(upserts);
        return List.copyOf(ops);
    }

    private static <K, V> void requireUniqueKeys(List<Entry<K, V>> entries) {
        Set<K> seen = new HashSet<>();
        for (Entry<K, V> e : entries) {
            if (!seen.add(e.key())) {
                throw new IllegalArgumentException("duplicate stable key: " + e.key());
            }
        }
    }
}

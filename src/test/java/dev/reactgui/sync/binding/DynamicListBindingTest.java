package dev.reactgui.sync.binding;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Dynamic-list pins: keyset paging under concurrent inserts/deletes, stable-key diff ops. */
class DynamicListBindingTest {

    private static DynamicListBinding.Entry<String, String> e(String key) {
        return new DynamicListBinding.Entry<>(key, "v-" + key);
    }

    private static DynamicListBinding.Entry<String, String> e(String key, String value) {
        return new DynamicListBinding.Entry<>(key, value);
    }

    private static List<DynamicListBinding.Entry<String, String>> items(String... keys) {
        List<DynamicListBinding.Entry<String, String>> out = new ArrayList<>();
        for (String k : keys) {
            out.add(e(k));
        }
        return out;
    }

    @Test
    void keysetPageAfterCursorSurvivesInsertBeforeAndCursorDeletion() {
        List<DynamicListBinding.Entry<String, String>> all =
                items("k01", "k02", "k03", "k04", "k05", "k06", "k07");
        var page = DynamicListBinding.pageAfter(all, "k03", 3, Comparator.naturalOrder());
        assertEquals(List.of("k04", "k05", "k06"), page.stream().map(DynamicListBinding.Entry::key).toList());
        // Concurrent insert before cursor + cursor key itself deleted: value comparison still pages correctly.
        List<DynamicListBinding.Entry<String, String>> mutated =
                items("k00", "k01", "k02", "k04", "k05", "k06", "k07");
        var pageAfterMutation = DynamicListBinding.pageAfter(mutated, "k03", 3, Comparator.naturalOrder());
        assertEquals(List.of("k04", "k05", "k06"), pageAfterMutation.stream().map(DynamicListBinding.Entry::key).toList(),
                "no duplicates/skips from inserts before cursor or cursor deletion");
    }

    @Test
    void pinnedWindowRefreshPatchesOnlyChangedKey() {
        DynamicListBinding<String, String> binding = new DynamicListBinding<>(Comparator.<String>naturalOrder(), 3);
        var initial = binding.initialPage(items("k01", "k02", "k03", "k04", "k05", "k06"), "k03", 1);
        assertEquals(List.of("k04", "k05", "k06"), initial.entries().stream().map(DynamicListBinding.Entry::key).toList());

        // Insert before window (k00) + change one in-window value (k05): window contents stable, one upsert.
        List<DynamicListBinding.Entry<String, String>> next = new ArrayList<>(
                items("k00", "k01", "k02", "k03", "k04"));
        next.add(e("k05", "CHANGED"));
        next.add(e("k06"));
        next.add(e("k07"));
        var ops = binding.refresh(next, 2);
        assertEquals(List.of(new DynamicListBinding.Upsert<>("k05", 1, "CHANGED")), ops);
        assertEquals(2, binding.pinnedRev());
    }

    @Test
    void advanceMovesWindowPastRenderedPage() {
        DynamicListBinding<String, String> binding = new DynamicListBinding<>(Comparator.<String>naturalOrder(), 2);
        binding.initialPage(items("k01", "k02", "k03", "k04", "k05"), null, 1);
        var next = binding.advance(items("k01", "k02", "k03", "k04", "k05"), 1);
        assertEquals(List.of("k03", "k04"), next.entries().stream().map(DynamicListBinding.Entry::key).toList());
        assertEquals("k02", binding.windowStartCursor());
    }

    @Test
    void stableKeyDiffEmitsRemoveMoveUpsertByKey() {
        var oldRendered = List.of(e("a", "1"), e("b", "2"), e("c", "3"));
        var newRendered = List.of(e("b", "2"), e("c", "9"), e("d", "4"));
        var ops = DynamicListBinding.diff(oldRendered, newRendered, Comparator.naturalOrder());
        assertEquals(List.of(
                new DynamicListBinding.Remove<>("a", 0),
                new DynamicListBinding.Move<>("b", 1, 0),
                new DynamicListBinding.Upsert<>("c", 1, "9"),
                new DynamicListBinding.Upsert<>("d", 2, "4")), ops);
    }

    @Test
    void pureReorderEmitsMovesOnly() {
        var ops = DynamicListBinding.diff(List.of(e("a"), e("b")), List.of(e("b"), e("a")),
                Comparator.naturalOrder());
        assertEquals(List.of(
                new DynamicListBinding.Move<>("b", 1, 0),
                new DynamicListBinding.Move<>("a", 0, 1)), ops);
    }

    @Test
    void duplicateKeysRejected() {
        assertThrows(IllegalArgumentException.class, () ->
                DynamicListBinding.pageAfter(List.of(e("a"), e("a")), null, 5, Comparator.naturalOrder()));
        assertThrows(IllegalArgumentException.class, () ->
                DynamicListBinding.diff(List.of(e("a"), e("a")), List.of(e("a")), Comparator.naturalOrder()));
    }
}

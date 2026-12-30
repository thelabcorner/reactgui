package dev.reactgui.example;

import dev.reactgui.Binding;
import dev.reactgui.ClickCtx;
import dev.reactgui.ItemKind;
import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import dev.reactgui.Texts;
import dev.reactgui.dx.Chrome;
import dev.reactgui.dx.ItemBuilder;
import dev.reactgui.dx.Layout;
import org.bukkit.Material;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Dynamic paginated list (T1/T5 projection): async {@link LoadState} with
 * skeleton/empty/error cards, page size derived from the layout content region
 * (28 in the framed 6-row mask), canonical paged footer via Chrome.
 *
 * <pre>
 *   #########
 *   #.......#
 *   #.......#
 *   #.......#
 *   #.......#
 *   B&lt;##i##&gt;X
 * </pre>
 */
public final class DynamicListScreen {
    private DynamicListScreen() {}

    static final Layout LAYOUT = Layout.of(
            "#########",
            "#.......#",
            "#.......#",
            "#.......#",
            "#.......#",
            "B<##i##>X");

    public static final int PAGE_SIZE = LAYOUT.slots('.').length; // 28

    public static <T> RenderPlan render(
            String title,
            LoadState<T> state,
            int requestedPage,
            Function<T, SlotSpec> entrySpec,
            Function<T, Binding> entryBinding,
            Consumer<ClickCtx> onRetry,
            Consumer<ClickCtx> onBack,
            Consumer<ClickCtx> onPrev,
            Consumer<ClickCtx> onNext) {

        RenderPlan.Builder plan = RenderPlan.builder(6, Texts.title(title));
        SlotSpec border = Chrome.filler(Material.GRAY_STAINED_GLASS_PANE);
        plan.fill(LAYOUT.slots('#'), border);
        int[] content = LAYOUT.slots('.');
        int center = content[content.length / 2];

        Pager pager;
        if (state instanceof LoadState.Ready readyRaw) {
            @SuppressWarnings("unchecked")
            LoadState.Ready<T> ready = (LoadState.Ready<T>) readyRaw;
            pager = new Pager(ready.totalItems(), PAGE_SIZE, requestedPage);
            if (ready.rows().isEmpty()) {
                plan.place(center, Chrome.emptyCard("No entries yet", "Entries you create will appear here"));
            } else {
                List<T> slice = pager.slice(ready.rows());
                for (int i = 0; i < slice.size(); i++) {
                    T entry = slice.get(i);
                    Binding binding = entryBinding == null ? null : entryBinding.apply(entry);
                    plan.place(content[i], entrySpec.apply(entry), binding);
                }
            }
        } else if (state instanceof LoadState.Error err0) {
            LoadState.Error<T> err = (LoadState.Error<T>) err0;
            pager = new Pager(0, PAGE_SIZE, 0);
            plan.place(center, Chrome.errorCard(
                    "Could not load entries",
                    err.message() == null || err.message().isBlank() ? "Something went wrong" : err.message(),
                    onRetry == null ? ctx -> {} : onRetry));
        } else {
            pager = new Pager(0, PAGE_SIZE, 0);
            plan.place(center, Chrome.loadingCard("Loading entries", "From the store"));
        }

        Chrome.pagedFooter(plan, LAYOUT, Material.GRAY_STAINED_GLASS_PANE,
                new Chrome.PageView(pager.page(), pager.pageCount(), pager.totalItems()),
                new Chrome.FooterActions(onBack, onPrev, onNext, null));
        return plan.build();
    }
}

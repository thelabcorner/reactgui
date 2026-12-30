package dev.reactgui.dx;

import dev.reactgui.Binding;
import dev.reactgui.ClickCtx;
import dev.reactgui.ItemKind;
import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;

/**
 * Shared screen chrome (contracts/api-v1 S2): canonical footer navigation, paged
 * footer (dim-at-ends, hide-single-page, indicator stack amount = page), state cards,
 * toggle/stepper. Controls never move between sibling screens.
 */
public final class Chrome {
    private Chrome() {}

    public record PageView(int page, int pageCount, int totalItems) {}

    /** Nullable handlers: null back = root screen (filler), null close = ctx.close(). */
    public record FooterActions(
            Consumer<ClickCtx> onBack,
            Consumer<ClickCtx> onPrev,
            Consumer<ClickCtx> onNext,
            Consumer<ClickCtx> onClose) {
        public static FooterActions closeOnly() { return new FooterActions(null, null, null, null); }
    }

    public static SlotSpec filler(Material material) {
        return ItemBuilder.of(material)
                .key("filler:" + material.name().toLowerCase())
                .kind(ItemKind.DECORATION)
                .hideTooltip()
                .build();
    }

    public static Placed closeButton(SlotSpec spec) {
        return Placed.of(spec, Binding.of(ItemKind.CLOSE, ClickCtx::close));
    }

    public static Placed backButton(SlotSpec spec) {
        return Placed.of(spec, Binding.of(ItemKind.NAV, ClickCtx::back));
    }

    public static SlotSpec closeSpec() {
        return ItemBuilder.of(Material.BARRIER).key("nav:close").kind(ItemKind.CLOSE)
                .name("<muted>Close").build();
    }

    public static SlotSpec backSpec(String label) {
        return ItemBuilder.of(Material.ARROW).key("nav:back").kind(ItemKind.NAV)
                .name("<primary>" + label).lore("<muted>Return to previous screen")
                .cta("<accent>▸ <text>Click to go back").build();
    }

    /**
     * Simple footer: Back at footer+0 (if handler given), Close at footer+8.
     * For non-6-row layouts pass the layout whose last row is the footer.
     */
    public static void footerNav(RenderPlan.Builder plan, Layout layout, Material fillerMat, FooterActions actions) {
        int fs = layout.footerStart();
        SlotSpec filler = filler(fillerMat);
        plan.fill(layout.footerSlots(), filler);
        if (actions.onBack() != null) {
            plan.place(fs, backSpec("Back"), Binding.of(ItemKind.NAV, actions.onBack()));
        }
        Consumer<ClickCtx> close = actions.onClose() != null ? actions.onClose() : ClickCtx::close;
        plan.place(fs + 8, closeSpec(), Binding.of(ItemKind.CLOSE, close));
    }

    /**
     * Canonical paged footer: Back fs+0, Prev fs+1, Indicator fs+4, Next fs+7, Close fs+8.
     * Single page: arrows + indicator collapse to filler (no dead UI). At either end the
     * arrow dims to an INFO spec instead of moving (no layout shift). Shift-click jumps
     * 5 pages — the handler reads {@code ctx.shift()}.
     */
    public static void pagedFooter(RenderPlan.Builder plan, Layout layout, Material fillerMat,
                                   PageView page, FooterActions actions) {
        int fs = layout.footerStart();
        SlotSpec filler = filler(fillerMat);
        plan.fill(layout.footerSlots(), filler);

        if (actions.onBack() != null) {
            plan.place(fs, backSpec("Back"), Binding.of(ItemKind.NAV, actions.onBack()));
        }

        if (page.pageCount() > 1) {
            plan.place(fs + 1, arrowSpec(page.page() > 0, false),
                    page.page() > 0 && actions.onPrev() != null
                            ? Binding.accepting(ItemKind.NAV, actions.onPrev(), ClickType.LEFT, ClickType.SHIFT_LEFT)
                            : null);
            plan.place(fs + 7, arrowSpec(page.page() < page.pageCount() - 1, true),
                    page.page() < page.pageCount() - 1 && actions.onNext() != null
                            ? Binding.accepting(ItemKind.NAV, actions.onNext(), ClickType.LEFT, ClickType.SHIFT_LEFT)
                            : null);
            SlotSpec indicator = ItemBuilder.of(Material.PAPER)
                    .key("page:indicator").kind(ItemKind.INFO)
                    .amount(Math.min(99, page.page() + 1))
                    .name("<text>Page <primary>" + (page.page() + 1) + "<muted> / " + page.pageCount())
                    .lore("<muted>" + page.totalItems() + " entries")
                    .blank()
                    .lore("<faint>Shift-click arrows to jump 5 pages")
                    .build();
            plan.place(fs + 4, indicator);
        }

        Consumer<ClickCtx> close = actions.onClose() != null ? actions.onClose() : ClickCtx::close;
        plan.place(fs + 8, closeSpec(), Binding.of(ItemKind.CLOSE, close));
    }

    private static SlotSpec arrowSpec(boolean enabled, boolean forward) {
        String label = forward ? "Next page" : "Previous page";
        if (!enabled) {
            return ItemBuilder.of(Material.GRAY_DYE)
                    .key(forward ? "page:next-dim" : "page:prev-dim").kind(ItemKind.INFO)
                    .name("<faint>" + (forward ? "Last page" : "First page"))
                    .build();
        }
        return ItemBuilder.of(Material.ARROW)
                .key(forward ? "page:next" : "page:prev").kind(ItemKind.NAV)
                .name("<primary>" + label)
                .lore("<faint>Click <muted>1 page <faint>· Shift-click <muted>5 pages")
                .cta("<accent>▸ <text>Click to turn page")
                .build();
    }

    // ---- state cards -------------------------------------------------------------

    public static SlotSpec loadingCard(String titleMm, String hintMm) {
        return ItemBuilder.of(Material.CLOCK).key("card:loading").kind(ItemKind.INFO)
                .name("<muted>" + titleMm).lore("<muted>" + hintMm).build();
    }

    public static SlotSpec emptyCard(String titleMm, String hintMm) {
        return ItemBuilder.of(Material.STRUCTURE_VOID).key("card:empty").kind(ItemKind.INFO)
                .name("<muted>" + titleMm).lore("<text>" + hintMm).build();
    }

    public static Placed errorCard(String titleMm, String hintMm, Consumer<ClickCtx> onRetry) {
        SlotSpec spec = ItemBuilder.of(Material.BARRIER).key("card:error").kind(ItemKind.BUTTON)
                .name("<bad>" + titleMm).lore("<muted>" + hintMm)
                .cta("<accent>▸ <text>Click to retry").build();
        return Placed.of(spec, Binding.of(ItemKind.BUTTON, onRetry));
    }

    // ---- interactive components ----------------------------------------------------

    /** Toggle: icon follows state supplied by the caller; handler flips via onChange. */
    public static Placed toggle(boolean state, Function<Boolean, SlotSpec> specFor, Consumer<Boolean> onChange) {
        SlotSpec spec = specFor.apply(state);
        return Placed.of(spec, Binding.of(ItemKind.TOGGLE, ctx -> onChange.accept(!state)));
    }

    /** Stepper: LEFT decrements, RIGHT increments (explicit accepts), clamped to [min,max]. */
    public static Placed stepper(int value, int min, int max, Function<Integer, SlotSpec> specFor, IntConsumer onChange) {
        SlotSpec spec = specFor.apply(value);
        return Placed.of(spec, Binding.accepting(ItemKind.BUTTON, ctx -> {
            int next = ctx.click() == ClickType.RIGHT ? value + 1 : value - 1;
            next = Math.max(min, Math.min(max, next));
            if (next != value) onChange.accept(next);
        }, ClickType.LEFT, ClickType.RIGHT));
    }
}

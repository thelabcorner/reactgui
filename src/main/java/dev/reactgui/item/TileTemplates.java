package dev.reactgui.item;

import dev.reactgui.ItemKind;
import dev.reactgui.Palette;
import dev.reactgui.SlotSpec;
import dev.reactgui.Texts;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;

import java.util.List;
import java.util.Objects;

/**
 * Shipped hub/ticket tile templates (decisions/item-templates-feature): INFO tiles composed
 * through {@link LoreBuilder} sections (description -&gt; data -&gt; state, never a CTA on INFO),
 * producing canonical {@link SlotSpec}s keyed from the template ctx. State carries
 * already-bound components (user data bound via unparsed placeholders upstream); templates
 * themselves only compose, never parse or fetch.
 */
public final class TileTemplates {

    private TileTemplates() {}

    /** Hub balance/counts header tile. */
    public record HubHeaderState(Component balanceValue, int openTickets, Component statusLine) {}

    public static final ItemTemplate<HubHeaderState> HUB_HEADER = (state, ctx) -> {
        Objects.requireNonNull(state, "state");
        LoreBuilder builder = new LoreBuilder()
                .data(LoreBuilder.labelValue("Balance", state.balanceValue()),
                        LoreBuilder.labelValue("Open tickets", Integer.toString(state.openTickets())));
        if (state.statusLine() != null) {
            builder.state(state.statusLine());
        }
        return new SlotSpec(ctx.logicalKey(), Material.PAPER, 1,
                Texts.noItalic(Component.text("Your balance", Palette.TEXT)),
                builder.build(), null, null, false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
    };

    /** Ticket summary card (draw-reflection screen): data section + payout state line. */
    public record TicketCardState(long ticketId, long drawId, Component caughtLine, Component payoutLine) {}

    public static final ItemTemplate<TicketCardState> TICKET_CARD = (state, ctx) -> {
        Objects.requireNonNull(state, "state");
        LoreBuilder builder = new LoreBuilder()
                .data(LoreBuilder.labelValue("Draw", "#" + state.drawId()));
        if (state.caughtLine() != null) {
            builder.data(state.caughtLine());
        }
        if (state.payoutLine() != null) {
            builder.state(state.payoutLine());
        }
        return new SlotSpec(ctx.logicalKey(), Material.PAPER, 1,
                Texts.noItalic(Component.text("Ticket #" + state.ticketId(), Palette.PRIMARY)),
                builder.build(), null, null, false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
    };
}

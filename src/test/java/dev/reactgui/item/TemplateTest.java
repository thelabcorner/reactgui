package dev.reactgui.item;

import dev.reactgui.Palette;
import dev.reactgui.SlotSpec;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static dev.reactgui.item.BoardCells.Phase.RESULT;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Template SPI pins (decisions/item-templates-feature): purity via determinism (same ctx ->
 * equal SlotSpec, key included), lore order + CTA-last, lang seam, shipped tile templates.
 */
class TemplateTest {

    private static final TemplateCtx CTX = TemplateCtx.of(UUID.randomUUID(), "board:7");

    @Test void boardTemplatesDeterministicKeyStampedAndEqualToSpec() {
        BoardCellTemplates.BoardCellView view =
                new BoardCellTemplates.BoardCellView(7, RESULT, true, true);
        SlotSpec a = BoardCellTemplates.DERIVED.render(view, CTX);
        SlotSpec b = BoardCellTemplates.DERIVED.render(view, CTX);
        assertEquals(a, b);
        assertEquals("board:7", a.key());
        assertEquals(BoardCells.spec(7, RESULT, true, true), a);
        assertEquals(a, BoardCellTemplates.CAUGHT.render(view, CTX));
        assertEquals(BoardCells.spec(7, RESULT, false, false),
                BoardCellTemplates.NEITHER.render(
                        new BoardCellTemplates.BoardCellView(7, RESULT, false, false), CTX));
    }

    @Test void loreBuilderEnforcesSectionOrderAndCtaLast() {
        Component line = Component.text("x", Palette.TEXT);
        assertThrows(IllegalStateException.class,
                () -> new LoreBuilder().data(line).description(line));
        assertThrows(IllegalStateException.class,
                () -> new LoreBuilder().cta(line).state(line));
        LoreBuilder ok = new LoreBuilder().description(line).data(line).state(line).cta(line);
        assertTrue(ok.hasCta());
        assertEquals(4, ok.build().size());
    }

    @Test void loreBuilderCapsAtEightLines() {
        LoreBuilder builder = new LoreBuilder();
        for (int i = 0; i < 9; i++) {
            builder.data(Component.text("l" + i, Palette.TEXT));
        }
        assertThrows(IllegalArgumentException.class, builder::build);
    }

    @Test void labelValueShape() {
        Component lv = LoreBuilder.labelValue("Balance",
                Component.text("10 coins", Palette.ACCENT));
        assertEquals("Balance: 10 coins", ItemLint.plain(lv));
    }

    @Test void langSeamDefaultAndCustom() {
        assertEquals("some.key", ItemLint.plain(CTX.lang().byKey("some.key")));
        TemplateCtx custom = new TemplateCtx(UUID.randomUUID(), "k",
                key -> Component.text("resolved:" + key, Palette.PRIMARY));
        NameTemplate name = ctx -> ctx.lang().byKey("hub.title");
        assertEquals("resolved:hub.title", ItemLint.plain(name.render(custom)));
        assertEquals("hub.title", ItemLint.plain(name.render(CTX)));
    }

    @Test void hubAndTicketTilesCleanAndDeterministic() {
        TileTemplates.HubHeaderState hub = new TileTemplates.HubHeaderState(
                Component.text("250 coins", Palette.ACCENT), 3,
                Component.text("Draw in 12s", Palette.MUTED));
        SlotSpec h1 = TileTemplates.HUB_HEADER.render(hub, CTX);
        SlotSpec h2 = TileTemplates.HUB_HEADER.render(hub, CTX);
        assertEquals(h1, h2);
        assertTrue(ItemLint.validate(h1).isEmpty(), () -> ItemLint.validate(h1).toString());
        assertEquals(3, h1.lore().size()); // 2 data + 1 state, INFO never CTA

        TileTemplates.TicketCardState ticket = new TileTemplates.TicketCardState(
                5, 42, Component.text("Caught 2 of 5", Palette.SUCCESS),
                Component.text("Paid 100 coins", Palette.SUCCESS));
        SlotSpec t = TileTemplates.TICKET_CARD.render(ticket, CTX);
        assertEquals("Ticket #5", ItemLint.plain(t.name()));
        assertTrue(ItemLint.validate(t).isEmpty(), () -> ItemLint.validate(t).toString());
        assertEquals(t, TileTemplates.TICKET_CARD.render(ticket, CTX));
    }

    @Test void nameAndLoreTemplatesComposeIntoItemTemplate() {
        NameTemplate name = ctx -> Component.text("Headline", Palette.PRIMARY);
        LoreTemplate lore = ctx -> new LoreBuilder()
                .description(Component.text("About this", Palette.TEXT))
                .cta(Component.text("Click to open", Palette.PRIMARY))
                .build();
        ItemTemplate<Void> template = (state, ctx) -> new SlotSpec(ctx.logicalKey(),
                org.bukkit.Material.PAPER, 1, name.render(ctx), lore.render(ctx), null, null,
                false, SlotSpec.DEFAULT_HIDE_EXTRAS, dev.reactgui.ItemKind.BUTTON);
        SlotSpec spec = template.render(null, CTX);
        assertEquals("Headline", ItemLint.plain(spec.name()));
        assertEquals("Click to open",
                ItemLint.plain(spec.lore().get(spec.lore().size() - 1)));
        assertTrue(ItemLint.validate(spec).isEmpty(), () -> ItemLint.validate(spec).toString());
        assertEquals(List.of(), ItemLint.validate(spec));
    }
}

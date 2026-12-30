package dev.reactgui.item;

import dev.reactgui.ItemKind;
import dev.reactgui.Palette;
import dev.reactgui.SlotSpec;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** ItemLint rules + manual plain() walk (no server-only serializer classes off-server). */
class ItemLintTest {

    private static SlotSpec spec(Component name, List<Component> lore, boolean hideTooltip) {
        return new SlotSpec("test:1", Material.PAPER, 1, name, lore, null, null,
                hideTooltip, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
    }

    @Test void fillerShapeIsClean() {
        SlotSpec filler = new SlotSpec("test:filler", Material.GRAY_STAINED_GLASS_PANE);
        assertTrue(filler.hideTooltip());
        assertTrue(ItemLint.validate(filler).isEmpty());
    }

    @Test void plainWalksChildrenAndAppends() {
        Component lv = LoreBuilder.labelValue("Balance",
                Component.text("10 coins", Palette.ACCENT));
        assertEquals("Balance: 10 coins", ItemLint.plain(lv));
        Component nested = Component.text("a").append(Component.text("b").append(Component.text("c")));
        assertEquals("abc", ItemLint.plain(nested));
    }

    @Test void validateReportsLengthBoldAndGhostTooltip() {
        SlotSpec longName = spec(Component.text("a".repeat(25), Palette.TEXT), List.of(), false);
        assertTrue(ItemLint.validate(longName).stream().anyMatch(v -> v.contains("24")),
                () -> ItemLint.validate(longName).toString());

        List<Component> nine = new ArrayList<>();
        for (int i = 0; i < 9; i++) nine.add(Component.text("l" + i));
        SlotSpec longLore = spec(null, nine, false);
        assertTrue(ItemLint.validate(longLore).stream().anyMatch(v -> v.contains("8 lines")),
                () -> ItemLint.validate(longLore).toString());

        Component boldLore = Component.text("shout").decoration(TextDecoration.BOLD, true);
        SlotSpec bold = spec(null, List.of(boldLore), false);
        assertTrue(ItemLint.validate(bold).stream().anyMatch(v -> v.contains("bold")),
                () -> ItemLint.validate(bold).toString());

        SlotSpec ghost = spec(Component.text("x", Palette.TEXT), List.of(), true);
        assertTrue(ItemLint.validate(ghost).stream().anyMatch(v -> v.contains("ghost")),
                () -> ItemLint.validate(ghost).toString());

        SlotSpec bang = spec(Component.text("Hello!", Palette.TEXT), List.of(), false);
        assertTrue(ItemLint.validate(bang).stream().anyMatch(v -> v.contains("!")),
                () -> ItemLint.validate(bang).toString());
    }
}

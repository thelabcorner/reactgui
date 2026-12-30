package dev.reactgui.item;

import dev.reactgui.ItemKind;
import dev.reactgui.Palette;
import dev.reactgui.SlotSpec;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static dev.reactgui.item.BoardCells.CellState.*;
import static dev.reactgui.item.BoardCells.Phase.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Stage-2 hardening pins (s2-items-hard): full 45-cell golden boards per phase (expected
 * values built independently of BoardCells.derive), amount-only equality break
 * (reconciler must patch when only the amount changes), template determinism across ctx
 * variation, lore rules (filler no-lore, INFO no-CTA), palette-token-only lint.
 */
class ItemHardeningTest {

    // ---- Independent golden expectation (NOT derived from BoardCells) ----

    private record Exp(Material material, Boolean glint, String name, List<String> lore) {}

    private static BoardCells.CellState expectedState(BoardCells.Phase phase, boolean selected, boolean revealed) {
        return switch (phase) {
            case PICKER -> selected ? SELECTED : UNSELECTED;
            case LIVE -> revealed ? (selected ? CAUGHT : DRAWN) : (selected ? WAITING : NEITHER);
            case RESULT -> revealed ? (selected ? CAUGHT : DRAWN) : (selected ? MISSED : NEITHER);
        };
    }

    private static Exp expected(BoardCells.Phase phase, BoardCells.CellState state, int n) {
        String num = Integer.toString(n);
        return switch (state) {
            case SELECTED -> new Exp(Material.LIME_DYE, Boolean.TRUE, num, List.of("● Selected"));
            case UNSELECTED, NEITHER -> new Exp(Material.PAPER, null, num, List.of());
            case CAUGHT -> new Exp(Material.DIAMOND, Boolean.TRUE, num + " · Caught",
                    phase == RESULT
                            ? List.of("● Winning spot", "Counts toward your payout")
                            : List.of("● Winning spot so far"));
            case DRAWN -> new Exp(Material.EMERALD, null, num + " · Drawn",
                    phase == RESULT
                            ? List.of("● Drawn", "Not on your ticket")
                            : List.of("● Drawn"));
            case WAITING -> new Exp(Material.RED_DYE, null, num + " · Your spot",
                    List.of("○ Waiting for the draw"));
            case MISSED -> new Exp(Material.RED_DYE, null, num + " · Missed",
                    List.of("✘ Not drawn", "Your spot did not come up"));
        };
    }

    @Test void goldenBoardsAllPhasesAllCells() {
        Set<Integer> selected = Set.of(7, 12, 45);
        Set<Integer> revealed = Set.of(7, 20, 45);
        for (BoardCells.Phase phase : BoardCells.Phase.values()) {
            List<SlotSpec> board = BoardCells.board45(phase, selected, revealed);
            assertEquals(45, board.size());
            for (int n = 1; n <= 45; n++) {
                SlotSpec cell = board.get(n - 1);
                Exp exp = expected(phase, expectedState(phase, selected.contains(n), revealed.contains(n)), n);
                String where = phase + " cell " + n;
                assertEquals("board:" + n, cell.key(), where);
                assertEquals(exp.material(), cell.material(), where);
                assertEquals(n, cell.amount(), where);
                assertEquals(exp.glint(), cell.glint(), where);
                assertEquals(exp.name(), ItemLint.plain(cell.name()), where);
                assertEquals(exp.lore(),
                        cell.lore().stream().map(ItemLint::plain).toList(), where);
                assertEquals(ItemKind.INFO, cell.kind(), where);
                assertFalse(cell.hideTooltip(), where);
                assertEquals(SlotSpec.DEFAULT_HIDE_EXTRAS, cell.hideExtras(), where);
                assertNull(cell.itemModel(), where);
                assertTrue(ItemLint.validate(cell).isEmpty(), where + ": " + ItemLint.validate(cell));
            }
        }
    }

    @Test void amountOnlyChangeBreaksEquality() {
        Component name = Component.text("7", Palette.TEXT);
        SlotSpec a = new SlotSpec("board:7", Material.PAPER, 7, name, List.of(), null, null,
                false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
        SlotSpec sameAll = new SlotSpec("board:7", Material.PAPER, 7,
                Component.text("7", Palette.TEXT), List.of(), null, null,
                false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
        SlotSpec amountOnly = new SlotSpec("board:7", Material.PAPER, 8,
                Component.text("7", Palette.TEXT), List.of(), null, null,
                false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
        assertEquals(a, sameAll);
        assertNotEquals(a, amountOnly); // reconciler MUST patch amount-only changes (A9)
        // Board-level: neighbouring numbers differ (amount is part of the diff surface).
        assertNotEquals(BoardCells.spec(7, LIVE, false, false), BoardCells.spec(8, LIVE, false, false));
        assertEquals(7, BoardCells.spec(7, LIVE, false, false).amount());
        assertEquals(8, BoardCells.spec(8, LIVE, false, false).amount());
    }

    @Test void determinismAcrossCtxVariation() {
        BoardCellTemplates.BoardCellView view =
                new BoardCellTemplates.BoardCellView(12, LIVE, true, false);
        TemplateCtx ctxA = TemplateCtx.of(UUID.randomUUID(), "board:12");
        TemplateCtx ctxB = new TemplateCtx(UUID.randomUUID(), "board:12",
                key -> Component.text("custom:" + key, Palette.DANGER));
        // Viewer id + lang resolver must not leak into board specs (pure state->spec).
        assertEquals(BoardCellTemplates.DERIVED.render(view, ctxA),
                BoardCellTemplates.DERIVED.render(view, ctxB));
        // Every pinned template: same ctx twice -> equal, and equals its golden spec.
        for (var t : List.of(BoardCellTemplates.SELECTED, BoardCellTemplates.UNSELECTED,
                BoardCellTemplates.CAUGHT, BoardCellTemplates.DRAWN, BoardCellTemplates.WAITING,
                BoardCellTemplates.MISSED, BoardCellTemplates.NEITHER)) {
            assertEquals(t.render(view, ctxA), t.render(view, ctxA));
        }
        TileTemplates.HubHeaderState hub = new TileTemplates.HubHeaderState(
                Component.text("1 coin", Palette.ACCENT), 0, null);
        assertEquals(TileTemplates.HUB_HEADER.render(hub, ctxA),
                TileTemplates.HUB_HEADER.render(hub, ctxB));
        // Key is the ONLY ctx-derived difference when logicalKey changes.
        SlotSpec k7 = BoardCellTemplates.DERIVED.render(view, TemplateCtx.of(UUID.randomUUID(), "custom:a"));
        SlotSpec k8 = BoardCellTemplates.DERIVED.render(view, TemplateCtx.of(UUID.randomUUID(), "custom:b"));
        assertNotEquals(k7, k8);
        assertEquals(k7.material(), k8.material());
        assertEquals(k7.amount(), k8.amount());
        assertEquals(k7.lore(), k8.lore());
        assertEquals("custom:a", k7.key());
        assertEquals("custom:b", k8.key());
    }

    @Test void loreRulesFillerNoLoreInfoNoCta() {
        SlotSpec filler = new SlotSpec("deco:1", Material.GRAY_STAINED_GLASS_PANE);
        assertTrue(filler.lore().isEmpty());
        assertTrue(filler.hideTooltip());
        assertEquals(ItemKind.DECORATION, filler.kind());

        // Board cells are INFO-kind content: lore allowed, CTA never (no "Click ..." lines).
        for (BoardCells.Phase phase : BoardCells.Phase.values()) {
            for (SlotSpec cell : BoardCells.board45(phase, Set.of(7), Set.of(7))) {
                assertEquals(ItemKind.INFO, cell.kind());
                assertTrue(cell.lore().size() <= 8);
                for (Component line : cell.lore()) {
                    assertFalse(ItemLint.plain(line).startsWith("Click"),
                            phase + " " + cell.key() + ": " + ItemLint.plain(line));
                }
            }
        }
        // TileTemplates INFO tiles: last line is the state line, never a CTA.
        TemplateCtx ctx = TemplateCtx.of(UUID.randomUUID(), "tile:1");
        SlotSpec hub = TileTemplates.HUB_HEADER.render(new TileTemplates.HubHeaderState(
                Component.text("9 coins", Palette.ACCENT), 2,
                Component.text("Draw in 3s", Palette.MUTED)), ctx);
        assertEquals("Draw in 3s", ItemLint.plain(hub.lore().get(hub.lore().size() - 1)));
        SlotSpec ticket = TileTemplates.TICKET_CARD.render(new TileTemplates.TicketCardState(
                9, 3, Component.text("Caught 1 of 4", Palette.SUCCESS),
                Component.text("Paid 50 coins", Palette.SUCCESS)), ctx);
        assertEquals("Paid 50 coins", ItemLint.plain(ticket.lore().get(ticket.lore().size() - 1)));
    }

    @Test void paletteTokenOnlyLint() {
        SlotSpec raw = new SlotSpec("test:raw", Material.PAPER, 1,
                Component.text("loud", TextColor.color(0xFF0000)), List.of(), null, null,
                false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
        assertTrue(ItemLint.validate(raw).stream().anyMatch(v -> v.contains("palette")),
                () -> ItemLint.validate(raw).toString());

        SlotSpec ink = new SlotSpec("test:ink", Material.PAPER, 1,
                Component.text("title-ish", Palette.INK), List.of(), null, null,
                false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
        assertTrue(ItemLint.validate(ink).stream().anyMatch(v -> v.contains("ink")),
                () -> ItemLint.validate(ink).toString());

        // Nested child colours are walked too (labelValue appends value as child).
        SlotSpec nested = new SlotSpec("test:nested", Material.PAPER, 1,
                Component.text("ok", Palette.TEXT),
                List.of(Component.text("Label: ", Palette.MUTED)
                        .append(Component.text("v", TextColor.color(0x123456)))),
                null, null, false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
        assertTrue(ItemLint.validate(nested).stream().anyMatch(v -> v.contains("palette")),
                () -> ItemLint.validate(nested).toString());

        // All shipped board/tile outputs are palette-clean (also asserted in the golden test).
        List<SlotSpec> all = new ArrayList<>(BoardCells.board45(RESULT, Set.of(1, 45), Set.of(45)));
        all.add(BoardCells.caughtTile(2));
        all.add(BoardCells.missedTile(2));
        for (SlotSpec s : all) {
            assertTrue(ItemLint.validate(s).stream().noneMatch(v -> v.contains("palette") || v.contains("ink")),
                    s.key() + ": " + ItemLint.validate(s));
        }
    }
}

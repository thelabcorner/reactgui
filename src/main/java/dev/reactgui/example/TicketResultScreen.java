package dev.reactgui.example;

import dev.reactgui.Binding;
import dev.reactgui.ItemKind;
import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import dev.reactgui.Texts;
import dev.reactgui.dx.BoardCellTemplates;
import dev.reactgui.dx.Chrome;
import dev.reactgui.item.BoardCells;
import dev.reactgui.dx.ItemBuilder;
import org.bukkit.Material;

import java.util.HashSet;
import java.util.Set;

/**
 * Ticket result / draw result — topology T1 (1:1 private snapshot): immutable
 * ticket + draw props, subscribes to NOTHING, re-render-free. Distinct final
 * state items per cell (caught/diamond+glint, drawn/emerald, missed/red-danger,
 * neither/paper), amount == number, payout summary header. Pass
 * {@code ticket == null} for the public draw-result board.
 *
 * <pre>
 *   [Back]                    [Summary]        [Close]
 *             [caught tile]           [missed tile]
 *   board cells 1..45 (slots 9..53)
 * </pre>
 */
public final class TicketResultScreen {
    private TicketResultScreen() {}

    public static RenderPlan render(TicketState ticket, DrawState draw) {
        String title = ticket == null ? "Draw #" + draw.id() : "Ticket #" + ticket.id() + " · Draw #" + draw.id();
        RenderPlan.Builder plan = RenderPlan.builder(6, Texts.title(title));

        plan.place(0, Chrome.backSpec("Back"), Binding.of(ItemKind.NAV, ctx -> ctx.back()));
        plan.place(8, Chrome.closeSpec(), Binding.of(ItemKind.CLOSE, ctx -> ctx.close()));

        Set<Integer> drawn = new HashSet<>(draw.numbers());
        Set<Integer> spots = ticket == null ? Set.of() : ticket.spots();

        if (ticket != null) {
            int caught = ticket.caughtIn(draw);
            int missed = ticket.spots().size() - caught;
            long payout = ticket.payoutFor(draw);
            String wheelLine = ticket.multiplier() ? "x" + draw.wheel() : "not applied";
            plan.place(4, ItemBuilder.of(Material.BOOK).key("result:summary").kind(ItemKind.INFO)
                    .name("<primary>Ticket #" + ticket.id())
                    .lore("<muted>Draw: <text>#" + draw.id() + " · Wheel " + wheelLine)
                    .lore("<muted>Caught: <text>" + caught + " of " + ticket.spots().size())
                    .lore("<muted>Bet: <text>" + DrawState.coins(ticket.betMinor()) + " coins per draw")
                    .lore("<muted>Payout: <accent>" + DrawState.coins(payout) + " coins")
                    .lore(payout > 0 ? "<ok>Paid" : "<muted>No prize")
                    .lore(BoardCells.legendLine())
                    .build());
            // Canonical tiles (amount = max(1,count), true count in name) — no hand-built copies.
            plan.place(2, BoardCells.caughtTile(caught));
            plan.place(6, BoardCells.missedTile(missed));
        } else {
            plan.place(4, ItemBuilder.of(Material.BOOK).key("result:summary").kind(ItemKind.INFO)
                    .name("<primary>Draw #" + draw.id())
                    .lore("<muted>Numbers: <text>" + draw.numbers())
                    .lore("<muted>Wheel: <text>x" + draw.wheel())
                    .build());
        }

        for (int n = 1; n <= KenoMath.BOARD_NUMBERS; n++) {
            boolean isDrawn = drawn.contains(n);
            boolean isSpot = spots.contains(n);
            // Canonical template: RESULT phase derives MISSED (never WAITING) for unrevealed spots.
            SlotSpec spec = BoardCells.spec(n, BoardCells.Phase.RESULT, isSpot, isDrawn);
            plan.place(BoardCellTemplates.slotFor(n), spec);
        }
        return plan.build();
    }
}

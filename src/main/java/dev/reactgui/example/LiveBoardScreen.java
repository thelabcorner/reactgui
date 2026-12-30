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

import java.util.Set;

/**
 * Live draw board — topology T3 (1:N derived broadcast): ONE shared {@link DrawState}
 * read model, N per-viewer replicas; the viewer's own spots are merged at render
 * from a private slice and never leak into another viewer's plan.
 * Updates flow by publish + flush (changed slots only) — never reopen-per-tick.
 *
 * <pre>
 *   [Draw#] [Lobby] [Phase ] [Wheel ] [Close]
 *   board cells 1..45 (slots 9..53): caught=diamond+glint, drawn=emerald,
 *   mine=red dye (primary), waiting, neither=paper; amount == number.
 * </pre>
 */
public final class LiveBoardScreen {
    private LiveBoardScreen() {}

    public static RenderPlan render(DrawState draw, Set<Integer> ownSpots, long nowMs) {
        RenderPlan.Builder plan = RenderPlan.builder(6, Texts.title("Live draw #" + draw.id()));
        Set<Integer> revealed = draw.revealedSet();

        plan.place(0, ItemBuilder.of(Material.BOOK).key("live:draw").kind(ItemKind.INFO)
                .name("<primary>Draw #" + draw.id())
                .lore("<muted>Shared live board for everyone")
                .build());

        plan.place(2, ItemBuilder.of(Material.PAPER).key("live:lobby").kind(ItemKind.INFO)
                .name("<muted>In this draw")
                .lore("<muted>Tickets in draw: <text>" + draw.ticketsInDraw())
                .build());

        String phaseLine = switch (draw.phase()) {
            case BETTING -> "Betting closes in " + DrawState.duration(draw.remainingMs(nowMs));
            case REVEALING -> "Drawing balls " + draw.revealedCount() + " / " + KenoMath.DRAWN_NUMBERS;
            case SETTLED -> "Settled — next draw soon";
            case PAUSED -> "Paused by staff";
        };
        plan.place(4, ItemBuilder.of(Material.CLOCK).key("live:phase").kind(ItemKind.INFO)
                .name("<primary>Live draw")
                .lore("<text>" + phaseLine)
                .build());

        String wheelText = draw.numbers().isEmpty() ? "Wheel drawn at close" : "Wheel x" + draw.wheel();
        plan.place(6, ItemBuilder.of(Material.AMETHYST_SHARD).key("live:wheel").kind(ItemKind.INFO)
                .name("<muted>Multiplier wheel")
                .lore("<text>" + wheelText)
                .build());

        plan.place(8, Chrome.closeSpec(), Binding.of(ItemKind.CLOSE, ctx -> ctx.close()));

        for (int n = 1; n <= KenoMath.BOARD_NUMBERS; n++) {
            boolean isRevealed = revealed.contains(n);
            boolean mine = ownSpots.contains(n);
            // Canonical template: state derived in item.BoardCells (LIVE phase), slot geometry from dx facade.
            SlotSpec spec = BoardCells.spec(n, BoardCells.Phase.LIVE, mine, isRevealed);
            plan.place(BoardCellTemplates.slotFor(n), spec);
        }
        return plan.build();
    }
}

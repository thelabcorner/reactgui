package dev.reactgui.example;

import dev.reactgui.Binding;
import dev.reactgui.ItemKind;
import dev.reactgui.RenderPlan;
import dev.reactgui.Texts;
import dev.reactgui.dx.Chrome;
import dev.reactgui.dx.ItemBuilder;
import org.bukkit.Material;

import java.util.function.Supplier;

/**
 * Hub (4 rows): balance header, hero destinations, canonical close.
 * Navigation targets are factories — Back re-renders fresh state, never a
 * stale captured Inventory.
 */
public final class HubScreen {
    private HubScreen() {}

    /** Navigation factories supplied by the wiring layer / test harness. */
    public record Links(Supplier<RenderPlan> live, Supplier<RenderPlan> tickets, Supplier<RenderPlan> history) {}

    public static RenderPlan render(long balanceMinor, int openTickets, Links links) {
        RenderPlan.Builder plan = RenderPlan.builder(4, Texts.title("Club Keno"));

        plan.place(4, ItemBuilder.of(Material.BOOK).key("hub:balance").kind(ItemKind.INFO)
                .name("<primary>Balance")
                .lore("<accent>" + DrawState.coins(balanceMinor) + " coins")
                .build());

        plan.place(11, ItemBuilder.of(Material.EMERALD).key("hub:live").kind(ItemKind.NAV)
                        .name("<primary>Live draw")
                        .lore("<muted>Watch the board reveal")
                        .cta("<accent>▸ <text>Click to open")
                        .glint(true)
                        .build(),
                Binding.of(ItemKind.NAV, ctx -> ctx.navigate("keno.live", links.live())));

        plan.place(13, ItemBuilder.of(Material.PAPER).key("hub:tickets").kind(ItemKind.NAV)
                        .name("<primary>My tickets")
                        .lore("<muted>Open tickets: <text>" + openTickets)
                        .cta("<accent>▸ <text>Click to open")
                        .build(),
                Binding.of(ItemKind.NAV, ctx -> ctx.navigate("keno.tickets", links.tickets())));

        plan.place(15, ItemBuilder.of(Material.CLOCK).key("hub:history").kind(ItemKind.NAV)
                        .name("<primary>Draw history")
                        .lore("<muted>Settled draws and boards")
                        .cta("<accent>▸ <text>Click to open")
                        .build(),
                Binding.of(ItemKind.NAV, ctx -> ctx.navigate("keno.history", links.history())));

        plan.place(31, Chrome.closeSpec(), Binding.of(ItemKind.CLOSE, ctx -> ctx.close()));
        return plan.build();
    }
}

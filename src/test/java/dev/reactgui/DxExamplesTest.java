package dev.reactgui;

import dev.reactgui.dx.BoardCellTemplates;
import dev.reactgui.dx.ItemBuilder;
import dev.reactgui.example.DrawState;
import dev.reactgui.example.DynamicListScreen;
import dev.reactgui.example.HubScreen;
import dev.reactgui.example.KenoMath;
import dev.reactgui.example.LiveBoardScreen;
import dev.reactgui.example.LoadState;
import dev.reactgui.example.MarkerDemo;
import dev.reactgui.example.Pager;
import dev.reactgui.example.TicketResultScreen;
import dev.reactgui.example.TicketState;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DxExamplesTest {

    private static final List<Integer> NUMBERS = List.of(7, 19, 4, 41, 2, 33, 8, 15, 22, 28, 36, 45);

    private static String plain(net.kyori.adventure.text.Component c) {
        return Texts.plain(c);
    }

    // ---- HEADLINE: Hub -> Live -> Hub -> Live never freezes (incident I4) ----

    @Test
    void hubLiveHubLiveNeverFreezes() {
        UUID a = UUID.randomUUID();
        long t0 = 1_000_000L;
        AtomicLong now = new AtomicLong(t0);
        AtomicReference<DrawState> draw = new AtomicReference<>(
                new DrawState(8, DrawState.Phase.BETTING, List.of(), 0, t0 + 60_000, 1, 3));

        HubScreen.Links links = new HubScreen.Links(
                () -> LiveBoardScreen.render(draw.get(), Set.of(), now.get()),
                () -> RenderPlan.builder(1, Texts.title("Tickets")).build(),
                () -> RenderPlan.builder(1, Texts.title("History")).build());
        var hubFactory = new FakeGuiRuntime.Factory("keno.hub",
                () -> HubScreen.render(100_000, 1, links));
        var liveFactory = new FakeGuiRuntime.Factory("keno.live",
                () -> LiveBoardScreen.render(draw.get(), Set.of(), now.get()));

        FakeGuiRuntime rt = new FakeGuiRuntime();
        rt.open(a, hubFactory);
        assertEquals("keno.hub", rt.session(a).current.id());

        // Hub -> Live (click). Deferred swap + stale Hub close delivered after registration.
        assertTrue(rt.click(a, 11, ClickType.LEFT));
        rt.runDeferred();
        assertEquals("keno.live", rt.session(a).current.id());
        assertEquals(List.of(a), rt.viewersOn("keno.live"), "viewer derived from sessions");

        // Ball 1 reveals and lands WITHOUT reopen.
        draw.set(draw.get().withNumbers(NUMBERS, 3).withRevealed(1));
        assertTrue(rt.flush(rt.session(a)) > 0, "flush applied ball 1 without reopen");
        SlotSpec ball1 = rt.session(a).applied.at(BoardCellTemplates.slotFor(7));
        assertEquals(Material.EMERALD, ball1.material());
        assertEquals(7, ball1.amount());
        assertTrue(plain(ball1.name()).contains("Drawn"));

        // Live -> Hub (command reopen): stale Live close must not kill the successor.
        rt.navigate(a, new FakeGuiRuntime.Factory("keno.hub", hubFactory.render()), false);
        rt.runDeferred();
        assertEquals("keno.hub", rt.session(a).current.id());

        // Hub -> Live AGAIN. The ClubKenoX freeze happened here.
        assertTrue(rt.click(a, 11, ClickType.LEFT));
        rt.runDeferred();
        assertEquals("keno.live", rt.session(a).current.id());
        assertEquals(List.of(a), rt.viewersOn("keno.live"));

        // Ball 2 reveals: board must show balls 1 AND 2 (not frozen at ball 1).
        draw.set(draw.get().withRevealed(2));
        rt.flushAll();
        SlotSpec b1 = rt.session(a).applied.at(BoardCellTemplates.slotFor(7));
        SlotSpec b2 = rt.session(a).applied.at(BoardCellTemplates.slotFor(19));
        assertEquals(Material.EMERALD, b1.material(), "ball 1 still shown");
        assertEquals(Material.EMERALD, b2.material(), "ball 2 landed after second navigation — NOT FROZEN");
        assertEquals(19, b2.amount());

        // Genuine ESC close disposes; no resurrection by deferred tasks.
        var liveInstance = rt.session(a).current;
        rt.onClose(a, liveInstance);
        assertFalse(rt.hasSession(a));
        assertTrue(rt.viewersOn("keno.live").isEmpty());
        rt.runDeferred();
        assertFalse(rt.hasSession(a));
    }

    // ---- Live board 1:N per-viewer projection (T3) + countdown derivation (I2 analogue) ----

    @Test
    void liveBoardPerViewerSpotsDivergeWithoutLeak() {
        DrawState draw = new DrawState(9, DrawState.Phase.REVEALING, NUMBERS, 2, 0, 2, 5);
        RenderPlan a = LiveBoardScreen.render(draw, Set.of(7), 0);
        RenderPlan b = LiveBoardScreen.render(draw, Set.of(19), 0);
        RenderPlan c = LiveBoardScreen.render(draw, Set.of(), 0);

        SlotSpec a7 = a.at(BoardCellTemplates.slotFor(7));
        assertEquals(Material.DIAMOND, a7.material());
        assertEquals(Boolean.TRUE, a7.glint());
        assertEquals(7, a7.amount());
        assertTrue(plain(a7.name()).contains("Caught"));

        assertEquals(Material.EMERALD, a.at(BoardCellTemplates.slotFor(19)).material(),
                "A sees 19 as merely drawn");
        assertEquals(Material.DIAMOND, b.at(BoardCellTemplates.slotFor(19)).material());
        assertEquals(Material.EMERALD, b.at(BoardCellTemplates.slotFor(7)).material());
        assertEquals(Material.EMERALD, c.at(BoardCellTemplates.slotFor(7)).material());
        assertEquals(Material.EMERALD, c.at(BoardCellTemplates.slotFor(19)).material());
        // Shared cells converge.
        assertEquals(a.at(BoardCellTemplates.slotFor(4)), c.at(BoardCellTemplates.slotFor(4)));
    }

    @Test
    void countdownDerivedFromAbsoluteDeadlineNotAccumulator() {
        long t0 = 5_000_000L;
        DrawState betting = new DrawState(10, DrawState.Phase.BETTING, List.of(), 0, t0 + 90_000, 1, 0);
        String at0 = plain(LiveBoardScreen.render(betting, Set.of(), t0).at(4).lore().get(0));
        // "Restart" 30s later: same absolute deadline, no pausedAt accumulator to lose.
        String at30 = plain(LiveBoardScreen.render(betting, Set.of(), t0 + 30_000).at(4).lore().get(0));
        assertTrue(at0.contains("1m 30s"), at0);
        assertTrue(at30.contains("1m 00s"), at30);
    }

    // ---- Ticket result 1:1 golden table (I5) ----

    @Test
    void ticketResultGoldenTable() {
        UUID owner = UUID.randomUUID();
        TicketState ticket = new TicketState(5, owner, Set.of(7, 19, 44), 1_000, false);
        DrawState draw = new DrawState(11, DrawState.Phase.SETTLED, NUMBERS, 12, 0, 1, 4);
        RenderPlan plan = TicketResultScreen.render(ticket, draw);

        SlotSpec summary = plan.at(4);
        String lore = plain(summary.lore().stream().reduce(net.kyori.adventure.text.Component.empty(),
                (x, y) -> x.append(net.kyori.adventure.text.Component.newline()).append(y)));
        assertTrue(lore.contains("Caught: 2 of 3"), lore);
        assertTrue(lore.contains("Payout: 20 coins"), lore); // 3 spots, caught 2 -> 2x on 10 coins

        assertEquals(2, plan.at(2).amount());
        assertTrue(plain(plan.at(2).name()).contains("2 caught"));
        assertEquals(1, plan.at(6).amount());
        assertTrue(plain(plan.at(6).name()).contains("1 missed"));

        SlotSpec caught = plan.at(BoardCellTemplates.slotFor(7));
        assertEquals(Material.DIAMOND, caught.material());
        assertEquals(Boolean.TRUE, caught.glint());
        assertEquals(7, caught.amount());

        SlotSpec drawnNotMine = plan.at(BoardCellTemplates.slotFor(4));
        assertEquals(Material.EMERALD, drawnNotMine.material());
        assertEquals(4, drawnNotMine.amount());

        SlotSpec missed = plan.at(BoardCellTemplates.slotFor(44));
        assertEquals(Material.RED_DYE, missed.material());
        assertTrue(plain(missed.name()).contains("Missed"));

        SlotSpec neither = plan.at(BoardCellTemplates.slotFor(1));
        assertEquals(Material.PAPER, neither.material());
        assertEquals(1, neither.amount());

        // Snapshot purity: re-render equals (subscribes to nothing, mutates nothing).
        assertEquals(plan, TicketResultScreen.render(ticket, draw));
        assertEquals(2000, ticket.payoutFor(draw));
        assertEquals(2, KenoMath.payoutMultiplier(3, 2));
    }

    // ---- Dynamic list ----

    @Test
    void dynamicListPagingFooterAndStates() {
        List<Integer> rows = IntStream.range(0, 100).boxed().toList();
        var entry = (java.util.function.Function<Integer, SlotSpec>) v ->
                ItemBuilder.of(Material.PAPER).key("entry:" + v).kind(ItemKind.INFO)
                        .name("<text>Entry " + v).build();

        // Page 4 of 4: slice 84..99 at content start, indicator amount=4, next dimmed.
        RenderPlan p4 = DynamicListScreen.render("Entries",
                LoadState.ready(rows, 100), 3, entry, null, ctx -> {}, ctx -> {}, ctx -> {}, ctx -> {});
        assertEquals("Entry 84", plain(p4.at(10).name()));
        assertEquals(4, p4.at(49).amount());
        assertTrue(plain(p4.at(49).name()).contains("Page 4 / 4"));
        assertNotNull(p4.bindings().get(46), "prev bound");
        assertEquals(ItemKind.INFO, p4.at(52).kind(), "next dimmed at end");
        assertNull(p4.bindings().get(52));

        // Single page: arrows + indicator collapse to filler.
        RenderPlan single = DynamicListScreen.render("Entries",
                LoadState.ready(List.of(1, 2, 3), 3), 0, entry, null, ctx -> {}, ctx -> {}, ctx -> {}, ctx -> {});
        assertEquals(ItemKind.DECORATION, single.at(46).kind());
        assertEquals(ItemKind.DECORATION, single.at(49).kind());
        assertEquals(ItemKind.DECORATION, single.at(52).kind());

        // Loading / empty / error center cards (content[14] == slot 28).
        RenderPlan loading = DynamicListScreen.render("Entries",
                LoadState.loading(), 0, entry, null, ctx -> {}, ctx -> {}, ctx -> {}, ctx -> {});
        assertEquals(Material.CLOCK, loading.at(28).material());

        RenderPlan empty = DynamicListScreen.render("Entries",
                LoadState.ready(List.of(), 0), 0, entry, null, ctx -> {}, ctx -> {}, ctx -> {}, ctx -> {});
        assertEquals(Material.STRUCTURE_VOID, empty.at(28).material());

        RenderPlan error = DynamicListScreen.render("Entries",
                LoadState.error("store unavailable"), 0, entry, null, ctx -> {}, ctx -> {}, ctx -> {}, ctx -> {});
        assertEquals(Material.BARRIER, error.at(28).material());
        assertNotNull(error.bindings().get(28), "retry bound");

        // Shrink-under-page clamp + generation guard for async completion.
        assertEquals(0, new Pager(100, 28, 3).withTotal(10).page());
        assertEquals(1, Pager.pageCount(0, 28));
        var resource = new Object() {
            int gen; LoadState<?> state;
            boolean complete(int g, LoadState<?> s) {
                if (g < gen) return false;
                gen = g; state = s; return true;
            }
        };
        resource.complete(2, LoadState.ready(List.of(1), 1));
        assertFalse(resource.complete(1, LoadState.error("stale")));
        assertTrue(resource.state instanceof LoadState.Ready);
    }

    // ---- M:N shared-marker demo ----

    @Test
    void markerDemoFanOutRejectAndClear() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        dev.reactgui.sync.binding.SyncRoom<UUID> room = MarkerDemo.newRoom();
        room.join(a, dev.reactgui.sync.binding.SyncRoom.Role.EDITOR);
        room.join(b, dev.reactgui.sync.binding.SyncRoom.Role.EDITOR);
        Map<UUID, Integer> presence = Map.of(b, 1);

        FakeGuiRuntime rt = new FakeGuiRuntime();
        rt.open(a, new FakeGuiRuntime.Factory("demo.markers", () -> MarkerDemo.render(room, a, presence)));
        rt.open(b, new FakeGuiRuntime.Factory("demo.markers", () -> MarkerDemo.render(room, b, presence)));

        // A marks cell 0; B's projection updates without reopen.
        assertTrue(rt.click(a, 10, ClickType.LEFT));
        rt.flushAll();
        assertEquals(Material.EMERALD, rt.session(a).applied.at(10).material());
        assertEquals(Boolean.TRUE, rt.session(a).applied.at(10).glint());
        assertEquals(Material.RED_DYE, rt.session(b).applied.at(10).material());
        assertEquals(java.util.Optional.of(a), room.snapshot().cells().get("cell:0").current());

        // Presence is render-only: A sees B viewing cell 1.
        String cell1Lore = plain(MarkerDemo.render(room, a, presence).at(11).lore().stream()
                .reduce(net.kyori.adventure.text.Component.empty(),
                        (x, y) -> x.append(net.kyori.adventure.text.Component.newline()).append(y)));
        assertTrue(cell1Lore.contains("viewing"), cell1Lore);

        // B tries the occupied cell: rejected with reason, A's marker intact.
        assertTrue(rt.click(b, 10, ClickType.LEFT));
        assertTrue(rt.session(b).denials.toString().contains("Cell taken"), rt.session(b).denials.toString());
        assertEquals(java.util.Optional.of(a), room.snapshot().cells().get("cell:0").current());

        // A clears own marker; B now sees empty.
        assertTrue(rt.click(a, 10, ClickType.LEFT));
        rt.flushAll();
        assertEquals(Material.PAPER, rt.session(b).applied.at(10).material());
        assertEquals(java.util.Optional.empty(), room.snapshot().cells().get("cell:0").current());

        // Stale-rev intent on the now-empty cell rejects (no silent overwrite).
        var stale = room.submit(new dev.reactgui.sync.binding.SyncRoom.Intent<UUID>(
                MarkerDemo.ROOM_ID, b, 99, "cell:0", dev.reactgui.sync.binding.SyncRoom.OpKind.SET, b, 0, "stale-test"));
        assertTrue(stale instanceof dev.reactgui.sync.ApplyResult.Rejected);
        assertEquals(dev.reactgui.sync.ApplyResult.Reason.STALE_REV,
                ((dev.reactgui.sync.ApplyResult.Rejected<UUID>) stale).reason());
    }

    // ---- Submit guard (I1) + handler containment ----

    @Test
    void submitGuardAbsorbsDoubleClickAndReplaysWithinTtlAfterThrow() {
        UUID viewer = UUID.randomUUID();
        var now = new java.util.concurrent.atomic.AtomicLong(1_000_000L);
        SubmitGuard guard = new SubmitGuard(now::get);
        var runs = new java.util.concurrent.atomic.AtomicInteger();
        boolean[] nested = new boolean[2];
        boolean outer = guard.trySubmit(viewer, "buy:1", () -> {
            runs.incrementAndGet();
            nested[0] = guard.trySubmit(viewer, "buy:1", runs::incrementAndGet); // LEFT,LEFT,DOUBLE_CLICK burst
        });
        assertTrue(outer);
        assertFalse(nested[0]);
        assertEquals(1, runs.get());

        assertThrows(RuntimeException.class, () -> guard.trySubmit(viewer, "buy:2", () -> {
            throw new RuntimeException("economy threw after debit");
        }));
        assertFalse(guard.isInFlight(viewer, "buy:2"), "in-flight released in finally — never wedged");
        assertFalse(guard.trySubmit(viewer, "buy:2", runs::incrementAndGet),
                "M7 retained-key TTL: retry within TTL replays, never re-executes");
        assertEquals(1, runs.get());
        now.addAndGet(SubmitGuard.COMPLETED_TTL.toMillis());
        assertTrue(guard.trySubmit(viewer, "buy:2", runs::incrementAndGet),
                "post-TTL re-execution is observable");
        assertEquals(2, runs.get());
    }

    @Test
    void handlerExceptionContainedScreenStaysOpen() {
        UUID a = UUID.randomUUID();
        var factory = new FakeGuiRuntime.Factory("test.boom", () -> RenderPlan.builder(1, Texts.title("Boom"))
                .place(0, ItemBuilder.of(Material.BARRIER).kind(ItemKind.BUTTON).name("<text>Boom").build(),
                        Binding.of(ItemKind.BUTTON, ctx -> { throw new RuntimeException("boom"); }))
                .build());
        FakeGuiRuntime rt = new FakeGuiRuntime();
        rt.open(a, factory);
        assertTrue(rt.click(a, 0, ClickType.LEFT));
        assertEquals(1, rt.session(a).handlerErrors.size());
        assertTrue(rt.hasSession(a), "handler throw must not close the screen (ADR A17)");
    }

    // ---- SlotSpec equality including amount (ADR A9) ----

    @Test
    void slotSpecEqualityIncludesAmount() {
        SlotSpec x = ItemBuilder.of(Material.PAPER).key("board:7").amount(7)
                .kind(ItemKind.INFO).name("<text>7").build();
        SlotSpec y = ItemBuilder.of(Material.PAPER).key("board:7").amount(8)
                .kind(ItemKind.INFO).name("<text>7").build();
        SlotSpec z = ItemBuilder.of(Material.PAPER).key("board:7").amount(7)
                .kind(ItemKind.INFO).name("<text>7").build();
        assertNotEquals(x, y);
        assertEquals(x, z);
        assertEquals(x.hashCode(), z.hashCode());
    }
}

package dev.reactgui.example;

import dev.reactgui.Binding;
import dev.reactgui.ItemKind;
import dev.reactgui.RenderPlan;
import dev.reactgui.SlotSpec;
import dev.reactgui.Texts;
import dev.reactgui.dx.Chrome;
import dev.reactgui.dx.ItemBuilder;
import dev.reactgui.sync.ApplyResult;
import dev.reactgui.sync.binding.SyncRoom;
import org.bukkit.Material;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * M:N shared-marker demo (T4-shaped fan-in/fan-out, intent-only): many actors mark
 * shared cells through the canonical {@link SyncRoom} serialization point — clicks
 * become intents, OCC cells reject stale revisions, occupied cells reject busy,
 * and every viewer's projection re-renders from the committed snapshot (own
 * markers glint; presence is render-time only, never in the model revision).
 * Real cursor item transfer is deliberately NOT modelled (intent-only default).
 */
public final class MarkerDemo {
    private MarkerDemo() {}

    public static final String ROOM_ID = "demo.markers";
    public static final int CELLS = 9;

    private static final AtomicLong ACTOR_SEQ = new AtomicLong();

    static final int[] CELL_SLOTS = {10, 11, 12, 19, 20, 21, 28, 29, 30};

    public static String cellId(int cell) { return "cell:" + cell; }

    /** Creates a room with OCC cells declared (demo wiring; real apps declare at definition time). */
    public static SyncRoom<UUID> newRoom() {
        // Monotonic clock only (ADR-0003 M7): wall-clock jumps must not resurrect/expire keys early.
        SyncRoom<UUID> room = new SyncRoom<>(ROOM_ID, () -> System.nanoTime() / 1_000_000L, 30_000, 10_000);
        for (int c = 0; c < CELLS; c++) room.declareCell(cellId(c), SyncRoom.CellPolicy.OCC);
        return room;
    }

    /**
     * @param presence ephemeral viewerId -> cell being viewed (render-only, never committed)
     */
    public static RenderPlan render(SyncRoom<UUID> room, UUID viewerId, Map<UUID, Integer> presence) {
        SyncRoom.Snapshot<UUID> snapshot = room.snapshot();
        RenderPlan.Builder plan = RenderPlan.builder(4, Texts.title("Shared markers"));
        SlotSpec border = Chrome.filler(Material.GRAY_STAINED_GLASS_PANE);
        for (int s : new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 13, 17, 18, 22, 26}) plan.place(s, border);

        for (int cell = 0; cell < CELLS; cell++) {
            SyncRoom.CellView<UUID> view = snapshot.cells().get(cellId(cell));
            UUID owner = view == null ? null : view.current().orElse(null);
            long cellRev = view == null ? 0 : view.cellRev();
            boolean mine = viewerId.equals(owner);

            // Presence: another viewer looking at this cell (render-time only), lore before CTA.
            final int cellIdx = cell;
            boolean otherViewing = presence.entrySet().stream()
                    .anyMatch(e -> !e.getKey().equals(viewerId) && e.getValue() == cellIdx);

            ItemBuilder b = ItemBuilder.of(owner == null ? Material.PAPER : mine ? Material.EMERALD : Material.RED_DYE)
                    .key("marker:" + cell)
                    .kind(ItemKind.BUTTON)
                    .amount(cell + 1);
            if (owner == null) {
                b.name("<text>Cell " + (cell + 1)).lore("<muted>Empty");
                if (otherViewing) b.lore("<faint>Another player is viewing");
                b.cta("<accent>▸ <text>Click to mark");
            } else if (mine) {
                b.name("<ok>Your marker").lore("<muted>Cell " + (cell + 1)).glint(true)
                        .cta("<accent>▸ <text>Click to clear");
            } else {
                b.name("<bad>Marked").lore("<muted>Cell occupied by another player");
            }

            final int c = cell;
            Binding binding = Binding.of(ItemKind.BUTTON, ctx -> {
                // Idempotency key ties the double-click burst to this exact intent render.
                ctx.submit("marker:" + viewerId + ":" + c + ":" + cellRev, () -> {
                    SyncRoom.Snapshot<UUID> fresh = room.snapshot();
                    SyncRoom.CellView<UUID> cur = fresh.cells().get(cellId(c));
                    UUID curOwner = cur == null ? null : cur.current().orElse(null);
                    long curRev = cur == null ? 0 : cur.cellRev();
                    if (!mine && curOwner != null && !curOwner.equals(viewerId)) {
                        ctx.deny("<warn>Cell taken <text>by another player");
                        return;
                    }
                    SyncRoom.Intent<UUID> intent = new SyncRoom.Intent<>(
                            ROOM_ID, viewerId, ACTOR_SEQ.incrementAndGet(), cellId(c),
                            mine ? SyncRoom.OpKind.CLEAR : SyncRoom.OpKind.SET,
                            mine ? null : viewerId,
                            curRev,
                            "marker:" + viewerId + ":" + c + ":" + curRev + ":" + ACTOR_SEQ.get());
                    ApplyResult<UUID> result = room.submit(intent);
                    if (result instanceof ApplyResult.Rejected<UUID> rejected) {
                        ctx.deny(rejected.reason() == ApplyResult.Reason.CELL_BUSY
                                ? "<warn>Cell taken <text>by another player"
                                : "<warn>Board changed <text>refresh and retry");
                    }
                });
            });
            plan.place(CELL_SLOTS[cell], b.build(), binding);
        }

        plan.place(35, Chrome.closeSpec(), Binding.of(ItemKind.CLOSE, ctx -> ctx.close()));
        return plan.build();
    }
}

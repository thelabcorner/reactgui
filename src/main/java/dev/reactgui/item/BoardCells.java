package dev.reactgui.item;

import dev.reactgui.ItemKind;
import dev.reactgui.Palette;
import dev.reactgui.SlotSpec;
import dev.reactgui.Texts;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Number-board cells 1..45 as pure derived SlotSpecs (contracts SS5; canonical template
 * example, golden table I5). State is a pure function of (phase, selected, revealed/drawn):
 * no per-cell mutable flag exists anywhere. Live "revealed" is the prefix of the committed
 * draw order (caller passes the revealed set). WAITING exists only while the reveal is
 * incomplete; MISSED only at the final result — labelling an unrevealed own spot "missed"
 * early would be a correctness bug.
 *
 * <p>Amount-as-number: every cell renders amount == number AND the number in the name
 * (canonical {@link SlotSpec} name; the name is the authority, handlers never read
 * {@code getAmount()} for logic). Glint discipline: ONLY SELECTED and CAUGHT glint
 * (one meaning: "this number is yours/live"). Variants lifted from shipped ClubKenoX
 * KenoMenu (picker/live/result), palette-remapped per SS5. Key convention
 * {@code board:<n>} matches the dx preview ({@code dev.reactgui.dx.BoardCellTemplates});
 * slot geometry stays with layout/dx, not here.
 */
public final class BoardCells {

    private BoardCells() {}

    public static final int BOARD_NUMBERS = 45;

    public enum Phase { PICKER, LIVE, RESULT }

    public enum CellState { SELECTED, UNSELECTED, CAUGHT, DRAWN, WAITING, MISSED, NEITHER }

    private static Component text(String plain, net.kyori.adventure.text.format.TextColor color) {
        return Texts.noItalic(Component.text(plain, color));
    }

    private static Component bold(String plain, net.kyori.adventure.text.format.TextColor color) {
        return text(plain, color).decoration(TextDecoration.BOLD, true);
    }

    public static CellState derive(Phase phase, boolean selected, boolean revealedOrDrawn) {
        Objects.requireNonNull(phase, "phase");
        return switch (phase) {
            case PICKER -> selected ? CellState.SELECTED : CellState.UNSELECTED;
            case LIVE -> revealedOrDrawn
                    ? (selected ? CellState.CAUGHT : CellState.DRAWN)
                    : (selected ? CellState.WAITING : CellState.NEITHER);
            case RESULT -> revealedOrDrawn
                    ? (selected ? CellState.CAUGHT : CellState.DRAWN)
                    : (selected ? CellState.MISSED : CellState.NEITHER);
        };
    }

    public static SlotSpec spec(int number, Phase phase, boolean selected, boolean revealedOrDrawn) {
        return specForState(number, phase, derive(phase, selected, revealedOrDrawn));
    }

    /** Spec for an already-derived state (template factories pin the state explicitly). */
    public static SlotSpec specForState(int number, Phase phase, CellState state) {
        if (number < 1 || number > BOARD_NUMBERS) {
            throw new IllegalArgumentException("board number out of range 1.." + BOARD_NUMBERS + ": " + number);
        }
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(state, "state");
        String n = Integer.toString(number);
        String key = "board:" + number;
        return switch (state) {
            case SELECTED -> new SlotSpec(key, Material.LIME_DYE, number,
                    bold(n, Palette.ACCENT),
                    List.of(text("● Selected", Palette.SUCCESS)),
                    Boolean.TRUE, null, false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
            case UNSELECTED, NEITHER -> new SlotSpec(key, Material.PAPER, number,
                    text(n, Palette.TEXT), List.of(), null, null, false,
                    SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
            case CAUGHT -> new SlotSpec(key, Material.DIAMOND, number,
                    bold(n + " · Caught", Palette.ACCENT),
                    phase == Phase.RESULT
                            ? List.of(text("● Winning spot", Palette.SUCCESS),
                                    text("Counts toward your payout", Palette.TEXT))
                            : List.of(text("● Winning spot so far", Palette.SUCCESS)),
                    Boolean.TRUE, null, false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
            case DRAWN -> new SlotSpec(key, Material.EMERALD, number,
                    text(n + " · Drawn", Palette.SUCCESS),
                    phase == Phase.RESULT
                            ? List.of(text("● Drawn", Palette.SUCCESS),
                                    text("Not on your ticket", Palette.MUTED))
                            : List.of(text("● Drawn", Palette.SUCCESS)),
                    null, null, false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
            case WAITING -> new SlotSpec(key, Material.RED_DYE, number,
                    text(n + " · Your spot", Palette.PRIMARY),
                    List.of(text("○ Waiting for the draw", Palette.MUTED)),
                    null, null, false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
            case MISSED -> new SlotSpec(key, Material.RED_DYE, number,
                    text(n + " · Missed", Palette.DANGER),
                    List.of(text("✘ Not drawn", Palette.DANGER),
                            text("Your spot did not come up", Palette.TEXT)),
                    null, null, false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
        };
    }

    /** All 45 cells in number order (index = number-1); unmodifiable. */
    public static List<SlotSpec> board45(Phase phase, Set<Integer> selected, Set<Integer> revealedOrDrawn) {
        Objects.requireNonNull(selected, "selected");
        Objects.requireNonNull(revealedOrDrawn, "revealedOrDrawn");
        List<SlotSpec> cells = new ArrayList<>(BOARD_NUMBERS);
        for (int number = 1; number <= BOARD_NUMBERS; number++) {
            cells.add(spec(number, phase, selected.contains(number), revealedOrDrawn.contains(number)));
        }
        return List.copyOf(cells);
    }

    /** Result-screen legend line (shipped ClubKenoX wording, palette tokens). */
    public static Component legendLine() {
        return text("◆ Caught · ● Drawn · ✘ Missed · ○ Neither", Palette.MUTED);
    }

    /** Caught-count summary tile: amount = max(1, count); the true count is in the name. */
    public static SlotSpec caughtTile(int caught) {
        return new SlotSpec("board:caught", Material.DIAMOND, Math.max(1, caught),
                bold(caught + " caught", Palette.ACCENT),
                List.of(text("Winning spots on this ticket", Palette.TEXT)),
                caught > 0 ? Boolean.TRUE : Boolean.FALSE, null, false,
                SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
    }

    /** Missed-count summary tile: amount = max(1, count); the true count is in the name. */
    public static SlotSpec missedTile(int missed) {
        return new SlotSpec("board:missed", Material.RED_DYE, Math.max(1, missed),
                text(missed + " missed", Palette.DANGER),
                List.of(text("Your spots not drawn", Palette.TEXT)),
                null, null, false, SlotSpec.DEFAULT_HIDE_EXTRAS, ItemKind.INFO);
    }
}

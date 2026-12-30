package dev.reactgui.example;

import java.util.List;
import java.util.Set;

/**
 * Pure Club Keno math for the examples, mirrored from ClubKenoX {@code KenoGame}
 * (paytable, 5,000x cap after wheel). No Bukkit types — every rule unit-testable.
 */
public final class KenoMath {
    private KenoMath() {}

    public static final int BOARD_NUMBERS = 45;
    public static final int DRAWN_NUMBERS = 12;
    public static final long PAYOUT_CAP_MULTIPLE = 5000L;

    /** PAYTABLE[spots][caught] = multiplier per unit bet. Row 0 unused. */
    static final int[][] PAYTABLE = {
        {},
        {0, 3},
        {0, 0, 12},
        {0, 0, 2, 30},
        {0, 0, 1, 5, 100},
        {0, 0, 0, 1, 20, 700},
        {0, 0, 0, 2, 8, 60, 750},
        {0, 0, 0, 0, 5, 30, 250, 5000},
        {0, 0, 0, 0, 2, 10, 100, 1500, 25000},
        {0, 0, 0, 0, 0, 8, 40, 400, 7500, 100000},
        {3, 0, 0, 0, 0, 4, 12, 125, 2000, 50000, 100000},
    };

    public static int payoutMultiplier(int spots, int caught) {
        if (spots < 1 || spots > 10) throw new IllegalArgumentException("spots 1..10: " + spots);
        if (caught < 0 || caught > spots) throw new IllegalArgumentException("caught: " + caught);
        return PAYTABLE[spots][caught];
    }

    public static long payoutMinor(long betMinor, int spots, int caught, boolean multiplierTicket, int wheelValue) {
        if (betMinor <= 0) throw new IllegalArgumentException("bet must be positive");
        long mult = payoutMultiplier(spots, caught);
        if (multiplierTicket) {
            if (wheelValue < 1) throw new IllegalArgumentException("wheel >= 1");
            mult *= wheelValue;
        }
        mult = Math.min(mult, PAYOUT_CAP_MULTIPLE);
        return Math.multiplyExact(betMinor, mult);
    }

    public static int caught(Set<Integer> spots, List<Integer> drawn) {
        int n = 0;
        for (int number : drawn) if (spots.contains(number)) n++;
        return n;
    }
}

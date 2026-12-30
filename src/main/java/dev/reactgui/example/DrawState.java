package dev.reactgui.example;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Immutable shared draw model (T3: ONE read model, N per-viewer replicas).
 * Replaced wholesale on publish; screens derive everything else at render.
 * Time values are derived from the absolute {@code bettingCloseAtMs} — never
 * from tick accumulators or memory-only pause state (incident I2).
 */
public record DrawState(
        long id,
        Phase phase,
        List<Integer> numbers,
        int revealedCount,
        long bettingCloseAtMs,
        int wheel,
        int ticketsInDraw) {

    public enum Phase { BETTING, REVEALING, SETTLED, PAUSED }

    public DrawState {
        numbers = numbers == null ? List.of() : List.copyOf(numbers);
        revealedCount = Math.max(0, Math.min(revealedCount, numbers.size()));
    }

    /** Numbers revealed so far, in reveal order. */
    public List<Integer> revealedNumbers() {
        return numbers.subList(0, revealedCount);
    }

    public Set<Integer> revealedSet() {
        return new HashSet<>(revealedNumbers());
    }

    /** Bettting time left, derived from the absolute deadline at render time. */
    public long remainingMs(long nowMs) {
        return Math.max(0, bettingCloseAtMs - nowMs);
    }

    public DrawState withRevealed(int count) {
        return new DrawState(id, phase == Phase.BETTING && count > 0 ? Phase.REVEALING : phase,
                numbers, count, bettingCloseAtMs, wheel, ticketsInDraw);
    }

    public DrawState withPhase(Phase newPhase) {
        return new DrawState(id, newPhase, numbers, revealedCount, bettingCloseAtMs, wheel, ticketsInDraw);
    }

    public DrawState withNumbers(List<Integer> newNumbers, int wheelValue) {
        return new DrawState(id, Phase.REVEALING, newNumbers, 0, bettingCloseAtMs, wheelValue, ticketsInDraw);
    }

    static String duration(long ms) {
        long s = ms / 1000;
        if (s >= 60) return (s / 60) + "m " + String.format("%02ds", s % 60);
        return s + "s";
    }

    static String coins(long minor) {
        long whole = minor / 100;
        long rem = Math.abs(minor % 100);
        String w = String.format("%,d", whole);
        return rem == 0 ? w : w + "." + String.format("%02d", rem);
    }
}

package dev.reactgui.item;

import dev.reactgui.Palette;
import dev.reactgui.Texts;
import net.kyori.adventure.text.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Ordered lore composition (decisions/item-templates-feature): sections must be added in
 * rank order description -&gt; data -&gt; state -&gt; CTA, and the CTA line is terminal (nothing
 * may follow it). At most 8 lines total (contracts SS5). All lines are italic-off normalised
 * via the canonical {@link Texts} pipeline.
 */
public final class LoreBuilder {

    private static final int RANK_DESCRIPTION = 0;
    private static final int RANK_DATA = 1;
    private static final int RANK_STATE = 2;
    private static final int RANK_CTA = 3;

    private final List<Component> lines = new ArrayList<>();
    private int lastRank = -1;
    private boolean ctaAdded;

    public LoreBuilder description(Component... section) {
        return add(RANK_DESCRIPTION, section);
    }

    public LoreBuilder data(Component... section) {
        return add(RANK_DATA, section);
    }

    public LoreBuilder state(Component... section) {
        return add(RANK_STATE, section);
    }

    /** Terminal CTA line (interactive kinds only); nothing may be added after it. */
    public LoreBuilder cta(Component line) {
        add(RANK_CTA, line);
        ctaAdded = true;
        return this;
    }

    public boolean hasCta() {
        return ctaAdded;
    }

    public List<Component> build() {
        if (lines.size() > ItemLint.MAX_LORE_LINES) {
            throw new IllegalArgumentException(
                    "lore longer than " + ItemLint.MAX_LORE_LINES + " lines: " + lines.size());
        }
        return List.copyOf(lines);
    }

    private LoreBuilder add(int rank, Component... section) {
        if (ctaAdded) {
            throw new IllegalStateException("CTA must be the last lore line");
        }
        if (rank < lastRank) {
            throw new IllegalStateException(
                    "lore sections out of order (description -> data -> state -> CTA)");
        }
        lastRank = rank;
        for (Component line : section) {
            lines.add(Texts.noItalic(Objects.requireNonNull(line, "lore line")));
        }
        return this;
    }

    /** Reusable data line: muted "Label: " + value (value pre-bound safely by the caller). */
    public static Component labelValue(String label, Component value) {
        Objects.requireNonNull(value, "value");
        return Texts.noItalic(Component.text(label + ": ", Palette.MUTED))
                .append(Texts.noItalic(value));
    }

    public static Component labelValue(String label, String value) {
        return labelValue(label, Texts.noItalic(Component.text(value, Palette.TEXT)));
    }
}

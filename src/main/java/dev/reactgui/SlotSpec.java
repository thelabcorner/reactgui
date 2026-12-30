package dev.reactgui;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable description of one inventory slot (contracts/api-v1 S2/S5).
 * Structural equality INCLUDING amount is the reconciler's diff gate (ADR A9):
 * {@code isSimilar} ignores amount, and board numbers ARE amounts.
 * Amount is display legibility only (clamped 1..99); handlers never read it back.
 */
public record SlotSpec(
        String key,
        Material material,
        int amount,
        Component name,
        List<Component> lore,
        Boolean glint,
        Key itemModel,
        boolean hideTooltip,
        Set<String> hideExtras,
        ItemKind kind) {

    /** Vanilla tooltip components hidden by default so buttons read as UI cards, not gear. */
    public static final Set<String> DEFAULT_HIDE_EXTRAS = Set.of(
            "ATTRIBUTE_MODIFIERS", "ENCHANTMENTS", "STORED_ENCHANTMENTS", "UNBREAKABLE",
            "DYED_COLOR", "TRIM", "POTION_CONTENTS", "BANNER_PATTERNS", "FIREWORKS", "JUKEBOX_PLAYABLE");

    public SlotSpec {
        Objects.requireNonNull(key, "key");
        if (key.isBlank()) throw new IllegalArgumentException("key must not be blank");
        Objects.requireNonNull(material, "material");
        amount = Math.max(1, Math.min(99, amount));
        lore = lore == null ? List.of() : List.copyOf(lore);
        hideExtras = hideExtras == null ? DEFAULT_HIDE_EXTRAS : Set.copyOf(hideExtras);
        kind = kind == null ? ItemKind.INFO : kind;
    }

    /** Convenience for filler/decoration specs (tooltip fully hidden, no ghost tooltip). */
    public SlotSpec(String key, Material material) {
        this(key, material, 1, null, List.of(), null, null, true, DEFAULT_HIDE_EXTRAS, ItemKind.DECORATION);
    }
}

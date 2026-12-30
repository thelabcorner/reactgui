package dev.reactgui.dx;

import dev.reactgui.Binding;
import dev.reactgui.ClickCtx;
import dev.reactgui.ItemKind;
import dev.reactgui.SlotSpec;
import dev.reactgui.Texts;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Fluent builder for {@link SlotSpec} (premium ItemBuilder ergonomics, contract S5).
 * Enforces the house rules at build time: palette-tag MiniMessage only (raw hex is a
 * lint ERROR), CTA lore last and only on interactive kinds, DISABLED requires a reason.
 */
public final class ItemBuilder {
    private final Material material;
    private String key;
    private int amount = 1;
    private Component name;
    private final List<Component> lore = new ArrayList<>();
    private Boolean glint;
    private boolean hideTooltip;
    private boolean showExtras;
    private Key itemModel;
    private ItemKind kind = ItemKind.INFO;
    private String disabledReasonMm;

    private ItemBuilder(Material material) {
        this.material = material;
        this.key = material.name().toLowerCase();
    }

    public static ItemBuilder of(Material material) {
        return new ItemBuilder(material);
    }

    public ItemBuilder key(String key) { this.key = key; return this; }
    public ItemBuilder amount(int amount) { this.amount = amount; return this; }
    public ItemBuilder kind(ItemKind kind) { this.kind = kind; return this; }

    public ItemBuilder name(String miniMessage, TagResolver... resolvers) {
        this.name = Texts.mm(miniMessage, resolvers);
        return this;
    }

    public ItemBuilder name(Component component) {
        this.name = Texts.noItalic(component);
        return this;
    }

    public ItemBuilder lore(String... lines) {
        for (String line : lines) lore.add(Texts.mm(line));
        return this;
    }

    public ItemBuilder lore(List<String> lines) {
        for (String line : lines) lore.add(Texts.mm(line));
        return this;
    }

    public ItemBuilder lore(Component component) {
        lore.add(Texts.noItalic(component));
        return this;
    }

    public ItemBuilder blank() {
        lore.add(Component.empty());
        return this;
    }

    /** Call-to-action line. Must be the LAST lore line and only on interactive kinds. */
    public ItemBuilder cta(String miniMessage) {
        if (!kind.interactive) {
            throw new IllegalStateException("CTA lore on non-interactive kind " + kind + " (use kind BUTTON/NAV/etc.)");
        }
        lore.add(Texts.mm(miniMessage));
        return this;
    }

    /** Required when kind == DISABLED: the explanation shown on click. */
    public ItemBuilder disabledReason(String miniMessage) {
        this.disabledReasonMm = miniMessage;
        this.kind = ItemKind.DISABLED;
        return this;
    }

    public String disabledReasonMm() { return disabledReasonMm; }

    /** Enchantment glint: exactly one meaning per screen (selected/active/hero). */
    public ItemBuilder glint(boolean on) { this.glint = on; return this; }

    public ItemBuilder hideTooltip() { this.hideTooltip = true; return this; }

    /** Keep vanilla extras visible (attributes, enchants...). Default hides them. */
    public ItemBuilder showVanillaExtras() { this.showExtras = true; return this; }

    public ItemBuilder itemModel(Key key) { this.itemModel = key; return this; }

    public SlotSpec build() {
        if (kind == ItemKind.DISABLED && (disabledReasonMm == null || disabledReasonMm.isBlank())) {
            throw new IllegalStateException("DISABLED items require disabledReason(...) — locked buttons must explain themselves");
        }
        Set<String> hide = showExtras ? Set.of() : SlotSpec.DEFAULT_HIDE_EXTRAS;
        return new SlotSpec(key, material, amount, name, lore, glint, itemModel, hideTooltip, hide, kind);
    }

    /** Spec + binding pair in one call. */
    public Placed placed(Consumer<ClickCtx> handler) {
        return Placed.of(build(), Binding.of(kind, handler));
    }

    /** DISABLED spec + deny binding (error sound + actionbar reason wired by runtime). */
    public Placed disabledPlaced() {
        SlotSpec spec = build();
        String reason = disabledReasonMm;
        return Placed.of(spec, Binding.of(ItemKind.DISABLED, ctx -> ctx.deny(reason)));
    }
}

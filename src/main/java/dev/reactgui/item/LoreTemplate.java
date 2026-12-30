package dev.reactgui.item;

import net.kyori.adventure.text.Component;

import java.util.List;

/**
 * Lore-template level (decisions/item-templates-feature): an ordered, pure line composition
 * following the skill lore order description -&gt; data -&gt; state -&gt; CTA-last (CTA only on
 * interactive kinds), at most 8 lines. Build with {@link LoreBuilder}; sections are reusable
 * line templates ({@code labelValue}, state lines, {@code cta}, legends).
 */
@FunctionalInterface
public interface LoreTemplate {

    List<Component> render(TemplateCtx ctx);
}

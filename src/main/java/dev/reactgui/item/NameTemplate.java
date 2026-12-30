package dev.reactgui.item;

import net.kyori.adventure.text.Component;

/**
 * Item-name template level (decisions/item-templates-feature): a pure function
 * {@code TemplateCtx -> Component}. Palette tokens only; user data reaches a name only as an
 * already-bound component (callers bind via {@code Placeholder.unparsed} when parsing
 * canonical {@code Texts.mm} authored copy) — never by splicing raw strings into a
 * MiniMessage template (contracts SS5).
 */
@FunctionalInterface
public interface NameTemplate {

    Component render(TemplateCtx ctx);
}

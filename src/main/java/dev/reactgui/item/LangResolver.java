package dev.reactgui.item;

import dev.reactgui.Palette;
import dev.reactgui.Texts;
import net.kyori.adventure.text.Component;

/**
 * Lang-key seam for templates (decisions/item-templates-feature): authored copy may be keyed
 * and resolved here (config for looks, code for behaviour), but v1 ships code-first templates.
 * Implementations must bind user data via {@code Placeholder.unparsed} at the resolving call
 * site — this hook receives already-safe keys, never raw spliced strings.
 */
@FunctionalInterface
public interface LangResolver {

    Component byKey(String key);

    /** Fallback: the key itself as italic-off body text (visible in dev, never silent). */
    LangResolver KEY_AS_TEXT = key -> Texts.noItalic(Component.text(key, Palette.TEXT));
}

package dev.reactgui.item;

import dev.reactgui.Palette;
import dev.reactgui.SlotSpec;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Spec-layer lint (contracts SS5 [S premium 12] subset): name &lt;= 24 plain chars, lore
 * &lt;= 8 lines, no bold lore, no '!' shouting, no ghost tooltip (hideTooltip with a visible
 * name). Reported as violations for the QA snapshot gate rather than thrown at render time,
 * so user-data tiles fail the lint gate instead of fail-closing a session.
 *
 * <p>{@link #plain} is a manual component-tree walk (text leaves contribute content,
 * translatables their Adventure-5 {@code key()}): deliberately NOT
 * PlainTextComponentSerializer, whose Paper static init drags in server-only classes and
 * would poison pure spec-layer tests off-server (probe-verified in the items lane).
 */
public final class ItemLint {

    private ItemLint() {}

    public static final int MAX_NAME_CHARS = 24;
    public static final int MAX_LORE_LINES = 8;

    public static String plain(Component component) {
        Objects.requireNonNull(component, "component");
        StringBuilder out = new StringBuilder();
        appendPlain(component, out);
        return out.toString();
    }

    private static void appendPlain(Component component, StringBuilder out) {
        if (component instanceof TextComponent text) {
            out.append(text.content());
        } else if (component instanceof TranslatableComponent translatable) {
            out.append(translatable.key());
        }
        for (Component child : component.children()) {
            appendPlain(child, out);
        }
    }

    /** Violations for one spec (empty = clean). */
    public static List<String> validate(SlotSpec spec) {
        Objects.requireNonNull(spec, "spec");
        List<String> violations = new ArrayList<>();
        if (spec.name() != null) {
            String plainName = plain(spec.name());
            if (plainName.codePointCount(0, plainName.length()) > MAX_NAME_CHARS) {
                violations.add("name longer than " + MAX_NAME_CHARS + " chars: " + plainName.length());
            }
            if (plainName.contains("!")) {
                violations.add("name contains '!'");
            }
            if (spec.hideTooltip() && !plainName.isBlank()) {
                violations.add("hideTooltip with a visible name leaks a ghost tooltip");
            }
        }
        if (spec.lore().size() > MAX_LORE_LINES) {
            violations.add("lore longer than " + MAX_LORE_LINES + " lines: " + spec.lore().size());
        }
        for (Component line : spec.lore()) {
            if (line.style().decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE) {
                violations.add("bold lore line");
                break;
            }
        }
        // Palette-token-only (SS5 [S premium 05 SS8]): every explicit colour in name/lore
        // must be a canonical Palette token; INK is a title token and must never appear in
        // item text (it is dark-on-chest, illegible on the tooltip background).
        Set<TextColor> colors = new LinkedHashSet<>();
        if (spec.name() != null) collectColors(spec.name(), colors);
        for (Component line : spec.lore()) collectColors(line, colors);
        for (TextColor color : colors) {
            if (color.equals(Palette.INK)) {
                violations.add("ink (title) token used in item text");
            } else if (!ITEM_TOKENS.contains(color)) {
                violations.add(String.format("non-palette colour #%06X in item text", color.value()));
            }
        }
        return List.copyOf(violations);
    }

    private static final Set<TextColor> ITEM_TOKENS = Set.of(
            Palette.TEXT, Palette.MUTED, Palette.FAINT, Palette.PRIMARY, Palette.ACCENT,
            Palette.SUCCESS, Palette.WARNING, Palette.DANGER, Palette.GRAD_B);

    private static void collectColors(Component component, Set<TextColor> out) {
        TextColor color = component.style().color();
        if (color != null) out.add(color);
        for (Component child : component.children()) collectColors(child, out);
    }
}

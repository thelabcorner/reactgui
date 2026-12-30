package dev.reactgui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.ArrayList;
import java.util.List;

/**
 * One text pipeline (premium kernel, contracts/api-v1 S5): trusted MiniMessage with
 * palette tags for authored copy; player-influenced data ONLY via {@link #unparsed}.
 */
public final class Texts {
    private Texts() {}

    private static final MiniMessage TRUSTED = MiniMessage.builder()
            .tags(TagResolver.builder()
                    .resolver(StandardTags.defaults())
                    .resolver(Palette.tags())
                    .build())
            .build();

    /** Parse trusted MiniMessage; italics off unless the template sets them explicitly. */
    public static Component mm(String template, TagResolver... resolvers) {
        return noItalic(TRUSTED.deserialize(template, resolvers));
    }

    public static List<Component> lines(List<String> templates) {
        List<Component> out = new ArrayList<>(templates.size());
        for (String t : templates) out.add(mm(t));
        return out;
    }

    public static Component noItalic(Component c) {
        return c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /** Value that may contain '<': inserted as literal text, never parsed. */
    public static TagResolver unparsed(String key, String value) {
        return Placeholder.unparsed(key, value == null ? "" : value);
    }

    public static TagResolver component(String key, Component value) {
        return Placeholder.component(key, value);
    }

    /** Title helper: dark ink on the vanilla light-grey chest background. */
    public static Component title(String miniMessage) {
        return mm("<ink>" + miniMessage);
    }

    public static String plain(Component c) {
        return c == null ? "" : PlainTextComponentSerializer.plainText().serialize(c);
    }
}

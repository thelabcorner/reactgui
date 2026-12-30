package dev.reactgui;

import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Single source of truth for colour (premium "Nocturne" palette, contracts/api-v1 S5/S9).
 * Mirrored by {@code reactgui/palette.yml} on the classpath; PaletteContrastTest fails
 * if code and yml diverge. Raw hex literals must never appear outside this class.
 */
public final class Palette {
    private Palette() {}

    public static final TextColor TEXT = TextColor.color(0xE6E6F0);    // body copy, values
    public static final TextColor MUTED = TextColor.color(0x9A9AB0);   // labels, secondary copy
    public static final TextColor FAINT = TextColor.color(0x6B6B80);   // dividers, hints (decor only, 3.9:1)

    public static final TextColor PRIMARY = TextColor.color(0x7C9CFF); // interactive names
    public static final TextColor ACCENT = TextColor.color(0xF5C26B);  // ONE accent per screen

    public static final TextColor SUCCESS = TextColor.color(0x5EEAA0);
    public static final TextColor WARNING = TextColor.color(0xFF9966);
    public static final TextColor DANGER = TextColor.color(0xFF6B7A);

    public static final TextColor INK = TextColor.color(0x2B2B3A);     // TITLES on chest #C6C6C6 (8.15:1)
    public static final TextColor GRAD_B = TextColor.color(0xB18CFF);  // grad_a = PRIMARY

    /** WCAG backgrounds: tooltip (item text) and chest (titles). */
    public static final String TOOLTIP_BG = "#100010";
    public static final String CHEST_BG = "#C6C6C6";

    /** Token name -> hex literal, in palette.yml order. Used by the parity test. */
    public static Map<String, String> hexTokens() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("text", "#E6E6F0");
        m.put("muted", "#9A9AB0");
        m.put("faint", "#6B6B80");
        m.put("primary", "#7C9CFF");
        m.put("accent", "#F5C26B");
        m.put("success", "#5EEAA0");
        m.put("warning", "#FF9966");
        m.put("danger", "#FF6B7A");
        m.put("ink", "#2B2B3A");
        m.put("grad_b", "#B18CFF");
        return m;
    }

    /** Semantic MiniMessage tags: {@code <text> <muted> <faint> <primary> <accent> <ok> <warn> <bad> <ink>}. */
    public static TagResolver tags() {
        return TagResolver.builder()
                .resolver(TagResolver.resolver("text", Tag.styling(TEXT)))
                .resolver(TagResolver.resolver("muted", Tag.styling(MUTED)))
                .resolver(TagResolver.resolver("faint", Tag.styling(FAINT)))
                .resolver(TagResolver.resolver("primary", Tag.styling(PRIMARY)))
                .resolver(TagResolver.resolver("accent", Tag.styling(ACCENT)))
                .resolver(TagResolver.resolver("ok", Tag.styling(SUCCESS)))
                .resolver(TagResolver.resolver("warn", Tag.styling(WARNING)))
                .resolver(TagResolver.resolver("bad", Tag.styling(DANGER)))
                .resolver(TagResolver.resolver("ink", Tag.styling(INK)))
                .build();
    }
}

package dev.reactgui;

import dev.reactgui.example.DrawState;
import dev.reactgui.example.LiveBoardScreen;
import dev.reactgui.example.TicketResultScreen;
import dev.reactgui.example.TicketState;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * QA gates from contracts/api-v1 S9, in-Java mirrors of the Python tools:
 * palette code<->yml parity, WCAG contrast (contrast.py thresholds), and a
 * snapshot lint over rendered example plans (lint_gui_config.py core rules:
 * no legacy colour codes, lore bounds, no exclamation spam / ALL-CAPS names).
 */
class PaletteContrastTest {

    private static Map<String, String> parsePaletteYml() throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        try (InputStream in = PaletteContrastTest.class.getResourceAsStream("/reactgui/palette.yml")) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            boolean inPalette = false;
            Pattern kv = Pattern.compile("^\\s+([a-z_]+):\\s*\"(#[0-9A-Fa-f]{6})\"");
            for (String line : text.split("\n")) {
                if (line.startsWith("palette:")) { inPalette = true; continue; }
                if (line.startsWith("backgrounds:")) break;
                if (inPalette) {
                    Matcher m = kv.matcher(line);
                    if (m.find()) out.put(m.group(1), m.group(2).toUpperCase());
                }
            }
        }
        return out;
    }

    private static double luminance(String hex) {
        int n = Integer.parseInt(hex.substring(1), 16);
        return 0.2126 * lin(n >> 16) + 0.7152 * lin((n >> 8) & 255) + 0.0722 * lin(n & 255);
    }

    private static double lin(int c) {
        double v = c / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static double ratio(String fg, String bg) {
        double a = luminance(fg), b = luminance(bg);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    @Test
    void paletteCodeMatchesYml() throws Exception {
        Map<String, String> yml = parsePaletteYml();
        Map<String, String> code = new LinkedHashMap<>();
        Palette.hexTokens().forEach((k, v) -> code.put(k, v.toUpperCase()));
        assertEquals(code, yml, "palette.yml must mirror Palette.java exactly");
    }

    @Test
    void textTokensPassContrastOnTooltipInkOnChest() {
        // contrast.py rule: every TEXT token >= 4.5 on tooltip #100010; ink judged on chest.
        for (String token : List.of("text", "muted", "primary", "accent", "success", "warning", "danger", "grad_b")) {
            double r = ratio(Palette.hexTokens().get(token), Palette.TOOLTIP_BG);
            assertTrue(r >= 4.5, token + " on tooltip = " + r);
        }
        assertTrue(ratio(Palette.hexTokens().get("ink"), Palette.CHEST_BG) >= 4.5, "ink on chest");
        double faint = ratio(Palette.hexTokens().get("faint"), Palette.TOOLTIP_BG);
        assertTrue(faint < 4.5 && faint > 3.0, "faint is decor-only exempt by name, actual=" + faint);
    }

    @Test
    void renderedSnapshotsPassCoreLintRules() {
        List<Integer> numbers = List.of(7, 19, 4, 41, 2, 33, 8, 15, 22, 28, 36, 45);
        DrawState draw = new DrawState(9, DrawState.Phase.REVEALING, numbers, 2, 0, 2, 5);
        TicketState ticket = new TicketState(5, UUID.randomUUID(), Set.of(7, 19, 33), 1_000, false);
        List<RenderPlan> plans = List.of(
                LiveBoardScreen.render(draw, Set.of(7), 0),
                TicketResultScreen.render(ticket, draw));

        Pattern legacy = Pattern.compile("[&\\u00A7][0-9a-fk-orA-FK-OR]");
        for (RenderPlan plan : plans) {
            for (SlotSpec spec : plan.slots()) {
                if (spec == null) continue;
                assertTrue(spec.lore().size() <= 8, "lore <= 8 lines: " + spec.key());
                String name = spec.name() == null ? "" : Texts.plain(spec.name());
                assertFalse(legacy.matcher(name).find(), "legacy colour code in name: " + name);
                assertFalse(name.contains("!!"), "exclamation spam: " + name);
                long letters = name.chars().filter(Character::isLetter).count();
                long upper = name.chars().filter(Character::isUpperCase).count();
                assertFalse(letters > 4 && upper * 5L > letters * 3L, "ALL-CAPS name: " + name);
                for (var line : spec.lore()) {
                    String t = Texts.plain(line);
                    assertFalse(legacy.matcher(t).find(), "legacy colour code in lore: " + t);
                }
            }
        }
    }
}

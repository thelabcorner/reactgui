package dev.reactgui.item;

import java.util.Objects;
import java.util.UUID;

/**
 * Viewer context handed to every template (decisions/item-templates-feature): pure inputs
 * only — viewer UUID (never a live Player), the stable logical slot key (stamped onto the
 * produced {@code SlotSpec}), and the lang seam. No Bukkit API, no IO, no per-render PAPI
 * may enter through this record.
 */
public record TemplateCtx(UUID viewerId, String logicalKey, LangResolver lang) {

    public TemplateCtx {
        Objects.requireNonNull(logicalKey, "logicalKey");
        if (logicalKey.isBlank()) {
            throw new IllegalArgumentException("logicalKey must not be blank");
        }
        if (lang == null) {
            lang = LangResolver.KEY_AS_TEXT;
        }
    }

    public static TemplateCtx of(UUID viewerId, String logicalKey) {
        return new TemplateCtx(viewerId, logicalKey, LangResolver.KEY_AS_TEXT);
    }
}

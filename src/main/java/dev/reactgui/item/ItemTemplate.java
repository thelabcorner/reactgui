package dev.reactgui.item;

import dev.reactgui.SlotSpec;

/**
 * Item-template level: a pure function {@code (state, TemplateCtx) -> SlotSpec} producing the
 * canonical contracts SS2 spec directly (key stamped from {@link TemplateCtx#logicalKey()}).
 * No new render path: the reconciler's factory/cache/diff consumes the result unchanged, and
 * structural equality (incl. amount) gives free memoization.
 *
 * <p>Purity is normative: no Bukkit API, no IO, no per-render PAPI; same inputs must produce
 * equal outputs (randomness/time enter via ctx/state inputs only). Selectors in the
 * store/sync lanes derive the state slice; templates stay dumb state-&gt;spec mappings.
 */
@FunctionalInterface
public interface ItemTemplate<S> {

    SlotSpec render(S state, TemplateCtx ctx);
}

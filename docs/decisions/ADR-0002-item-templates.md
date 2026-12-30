# ADR-0002 — Item/name/lore templates as first-class pure components

- **Status:** Proposed (draft by items lane, 2026-12-30; migrated from the comet-freebuild
  prototype the same day — canonical home is ReactGUI `dev.reactgui.item`).
  Normative behaviour lands in contracts SS5 + shared `decisions/item-templates-feature`;
  this ADR records *why*. SlotSpec shape changes require this ADR + ack round (ADR-0001 SS10).
- **Owner:** items lane (SPI + factories, `dev.reactgui.item`); reconciler integrates;
  sync/store selectors derive state slices; dxqa consumes in examples + golden tests.

## Decision

Three template levels, all pure functions, no Bukkit/IO/PAPI inside:

1. `NameTemplate: TemplateCtx -> Component` — palette tokens only; user data arrives
   pre-bound as components (callers bind via `Placeholder.unparsed` when parsing canonical
   `Texts.mm` authored copy), never spliced into a MiniMessage string (contracts SS5).
2. `LoreTemplate: TemplateCtx -> List<Component>` — ordered composition via `LoreBuilder`:
   description -> data -> state -> CTA-last (CTA only on interactive kinds), <= 8 lines.
   Section order and CTA-terminal are enforced by the builder (rank + terminal flag).
   Reusable sections: `labelValue`, state lines, legends.
3. `ItemTemplate<S>: (S, TemplateCtx) -> SlotSpec` — a function component producing the
   canonical SS2 `dev.reactgui.SlotSpec` directly, key stamped from
   `TemplateCtx.logicalKey()`. No new render path: the reconciler factory/cache/diff
   consumes the result unchanged. `TemplateCtx` carries only pure inputs (viewer UUID,
   logical key, lang resolver): randomness/time must enter via ctx/state inputs or be
   derived by selectors, keeping outputs deterministic for equal inputs so structural
   equality (incl. amount) gives free memoization/bailout.

Shipped factories (`dev.reactgui.item`): `BoardCells` (pure `derive(phase, selected,
revealed)` + 7 variant specs: selected lime+glint / unselected paper / caught
diamond+glint / drawn emerald / waiting-live red-dye-primary / missed-final
red-dye-danger / neither paper; amount == number AND number in name, handlers never read
`getAmount()`), `BoardCellTemplates` (pinned per-state templates + derived),
`TileTemplates` (hub header, ticket card), count/legend tiles. The dx preview
(`dev.reactgui.dx.BoardCellTemplates`, "pending core reconciliation") can delegate to
`BoardCells` when dxqa chooses; both use key convention `board:<n>`.

ItemSpec-layer lint lives in `ItemLint` (name <= 24 plain chars, lore <= 8, no bold lore,
no '!', no ghost tooltip) with a manual plain-text walk (no server-only serializer classes
in the pure layer).

### Lang seam

Templates accept a `LangResolver` hook in `TemplateCtx` (config for looks, code for
behaviour); v1 ships code-first templates and the default resolver renders the key itself
(visible in dev, never silent). Any future lang-file MiniMessage strings MUST use unparsed
placeholders for user data.

## Rejected alternatives

| # | Alternative | Rejected because |
|---|---|---|
| T1 | String-format MiniMessage templates (`name = "<primary>%s"`) with spliced user data | Injection by construction; SS5 hard rule: authored markup and user data are different trust classes. Components compose; strings only enter via parsed authored copy + unparsed placeholders. |
| T2 | Per-screen hand-built stacks (ClubKenoX `item()` per screen) | No structural equality surface: every refresh rebuilds 45 stacks and whole-slot rewrites (ADR A9/A10 class). Templates over `SlotSpec` make bailout free and diffs slot-precise. |
| T3 | Template-owned IO/PAPI/per-render resolution | Breaks purity/threading contract (SS8): PAPI resolves on the entity thread at open/after-action only [S premium 09]; templates consuming it per render re-import the tick/poll class (ADR A15). State slices carry resolved values in. |
| T4 | Randomness/clock inside templates (shimmer phase from `System.currentTimeMillis()`) | Same ctx must yield equal specs or the bailout never fires (correctness unaffected, always-patch churn + flicker). Time enters as a derived ctx/state input from absolute timestamps (I2). |
| T5 | A separate items-lane `ItemSpec` type fieldwise-attached to `SlotSpec` (the comet prototype shape) | Forks the SS2 shape: two near-identical records, conversion tax at every boundary, drift risk (e.g. tooltipStyle/cmd fields the canonical SlotSpec v1 deliberately omits — deferred, not forgotten). With canonical `SlotSpec` landed, templates return it directly; if v1 SlotSpec ever needs tooltipStyle/cmd, that is an ADR amendment + ack round, not a parallel type. |
| T6 | Kind/sound/cooldown baked into the spec beyond canonical `SlotSpec.kind` | SS5 puts behaviour on the binding + canonical `ItemKind` (sound spec included); duplicating it in a second kind enum (the prototype did) forks the taxonomy. Visual defaults (tooltip/glint) stay in factories/builders. |
| T7 | Items-lane renderer (`render(ItemSpec)`) as a second render path | Explicitly banned by the templates decision ("no new render path"): `dev.reactgui.gui.ItemFactory` is the one canonical spec->stack path. Flagged gap for that lane: it sets no PDC icon mark and maps only 5 of the default-10 hide-extras names — fix belongs in `ItemFactory`, not a fork. |

## Consequences

- Sync/store selectors derive `BoardCellView`-style slices; templates stay dumb
  state->spec mappings (diff patches only changed cells).
- dxqa snapshot lint consumes `ItemLint.validate()` + palette parity over template &
  example outputs (contrast gate SS9); examples must use templates, not hand-built stacks.
- Open (non-blocking): lang-file authoring + key inventory; hero-gradient/shimmer
  templates (time-as-input pattern, one per screen); `TOOLTIP_STYLE`/CMD remain deferred
  until pack paths are client-verified and SlotSpec gains the fields by amendment;
  PDC icon-mark + full hide-extras mapping in `gui.ItemFactory` (reconciler lane).

## Sources

decisions/item-templates-feature; decisions/package-layout-and-pom-ownership;
contracts/api-v1 SS2/SS5/SS6/SS8/SS9; ADR-0001 (A9/A14/A15); premium refs 04/05/08/09/12;
gui-skill refs 03-05; shipped ClubKenoX KenoMenu board code (variant texts/materials).

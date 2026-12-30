# ADR-0003 — Components / QoL: higher-level component layer over the frozen v1 contract

- **Status:** Accepted (draft by dxqa lane 2026-12-30; accepted at the integrate gate / ship record v1.1). Amends nothing in
  `contracts/api-v1` by itself: items marked ADOPT fit v1 as-is; items marked
  ADAPT name the exact clause they touch. Anything needing a SlotSpec shape
  change still requires this ADR series + ack round (ADR-0001 §10).
  **Superseded clauses:** pre-ratification finally-release submit semantics are
  superseded by the ratified M7 retained-key TTL bullet below (implementation
  status recorded there); any earlier draft language implying release-on-completion
  or per-tick PAPI resolution is superseded by the Q21/Q27 adopted forms.
- **Source status — READ FIRST:** the external Claude Haiku QoL report
  (`research/qol-haiku` in shared state) was **absent at draft time** (checked
  2026-12-30; the prior investigation agent wedged on the host DB, a fresh
  agent is re-running it). This draft therefore triages the salvaged leads
  recorded in shared `decisions/item-templates-feature`, the contract §2
  component list, ADR-0002-item-templates open items, and the skill-bundle
  taxonomies (`research/skills-seed`). When `research/qol-haiku` lands, its
  proposals get a delta triage appended here — **no Haiku proposal is accepted
  by implication of this draft.**
  **UPDATE 2026-12-30:** digest landed in shared `research/qol-haiku`; delta
  triage appended below (Q25+). The absent-at-draft-time note above is retained for provenance.
- **Owner:** dxqa (components/chrome + examples); items (templates), events
  (input surfaces), sync/store (data-fed components) per assignment table.

## Decision: what a "component" is in ReactGUI

A component is a **pure placement function**: `(state slice, session state, ctx)
-> Placed(SlotSpec, Binding?)` or a batch of placements into a `RenderPlan`
builder. It owns no inventory, no subscription, no lifecycle. Subscriptions are
explicit selector+equality store subscriptions (§1); rendering is the pure
screen function (§2); spec production is the item templates
(ADR-0002-item-templates). Components compose those three layers — they never
fork them, and there is no second render path, no component instance registry,
and no stateful component base class.

Landed today on that model: `dx.Chrome` (filler, canonical footer/paged footer,
loading/empty/error cards, toggle, stepper), `dx.ItemBuilder`, `dx.Layout`,
`item.BoardCells`/`TileTemplates` + name/lore/item templates, `example.*`
screens proving the stack end-to-end (incl. the Hub→Live freeze regression).

## Triage

### ADOPT — fits frozen v1 as-is (no amendment)

| # | Proposal | Fit / evidence |
|---|---|---|
| Q1 | Header chrome (title band / header tile row) | §2 components list. Formalize in `dx.Chrome` (today: ad-hoc header placements in examples). dxqa. |
| Q2 | FooterNav + canonical paged footer (Back45/Prev46/Indicator49/Next52/Close53, dim-at-ends, hide-single-page) | Landed (`Chrome.footerNav/pagedFooter`); keep as the only footer. dxqa. |
| Q3 | PagedList, offset paging (28 from layout region) | Landed (`DynamicListScreen`+`Pager`, `sync.DynamicListBinding`). dxqa/sync verify only. |
| Q4 | Keyset/cursor PagedList for DB-backed lists | §3 T5 pins `(collectionRev, cursor)`; fits as-is. sync: confirm cursor-pinning test coverage in DynamicListBinding suite. |
| Q5 | Loading / Empty / Error(+retry) cards | Landed (`Chrome` cards). Keep skeleton-first rule (§1 Resource). dxqa. |
| Q6 | Toggle | Landed (`Chrome.toggle`). Pitch-by-new-state is a runtime binding concern, not a wrapper. dxqa. |
| Q7 | Stepper (LEFT−/RIGHT+, shift-jump) | Landed (`Chrome.stepper`). dxqa. |
| Q8 | Confirm (paid/destructive confirmation screen) | §2 list; `CONFIRM` kind 700 ms (§5). Implement as component: centered summary + Cancel/Confirm bindings via `ClickCtx.submit` (I1). dxqa. |
| Q9 | Slider (multi-cell range track, step + shift-jump) | Generalizes Stepper within the same binding model; pure fn of (value,min,max). dxqa. |
| Q10 | ProgressBar (lore-level bar + optional cell strip) | Pure template-level helper (items `LoreBuilder` section; cell strip = BoardCells-style pure fn). items. |
| Q11 | Tabs strip (NAV row, selected = glint) | Pure placements + NAV bindings; glint meaning stays "selected" (§5). dxqa. |
| Q12 | Picker grid surfaces (spot/item pickers) | Landed via `BoardCells` PICKER phase. items/dxqa. |
| Q13 | LegendTiles / count tiles | Landed canonically (`BoardCells.caughtTile/missedTile/legendLine`, `TileTemplates`). items. |
| Q14 | Client-side resolution in authored copy (`<lang:...>`, `<sprite>`) | §5-adjacent authored-copy option (premium ref02 "prefer the client"); no new type. items: document pattern + Bedrock-fallback note. |

### ADAPT — fits v1 with the stated rule/clarification (no parallel API)

| # | Proposal | Adaptation |
|---|---|---|
| Q15 | **InputSlot** (pass-through deposit slot) | Contract §6 already defines the only un-cancel path: whitelisted slots, incoming-item validation incl. offhand −1, contents returned on close/quit/disable. Implement as a component *specification* in dx + listener support in events; no §6 change needed, but events owns the un-cancel path and its dupe tests. **Owner: events (impl), dxqa (component shape).** |
| Q16 | **Dialog-API text input** (search fields, renames) | Preferred input surface per skills, but v1 §6 describes chest clicks only. Needs a §6 addendum: Dialog open/cancel lifecycle, validate+cap+plain-text treatment, reopen-origin rule, generation-checked callback (no resurrection, D3). Verify Dialog API on 26.3 first. **Owner: events.** |
| Q17 | **Search/filter field** | Session state (page/filter/reset) already §1 session scope; depends on Q16 for text entry. dxqa component (field + clear + result count) once Q16 lands. **Owner: dxqa after events Q16.** |
| Q18 | **Hero gradient name** (one per screen, 2-stop) | Palette `grad_b` exists; Oklab interpolation belongs in the name-template layer (items), ≤1 gradient/screen, never lore/lists (premium ref05). **Owner: items.** |
| Q19 | **Shimmer / loading animation template** | Time must enter as derived state, never template clock (ADR-0002-item-templates T4): phase derived from absolute timestamps, delivered via store throttled-ephemeral slice (≥200 ms, §1). One animation per screen. **Owner: items + store.** |
| Q20 | **File-backed lang templates** (YAML lang files → templates) | `LangResolver` seam already in `TemplateCtx`; add loader + fallback chain (locale → server default → en_US → never raw key, log once) + key-completeness check (premium ref10 §4). User data only via unparsed placeholders. **Owner: items (+dxqa lint gate).** |
| Q21 | **PAPI live values** | Reject per-tick/per-render resolution (see R5). Adopted form: resolved values arrive as store slices at contract cadence (on-open / after-action / timed ≥20 ticks for live displays, never per tick) — already §1/§8. **Owner: store (cadence), items (consumption).** |
| Q22 | **Signal auto-tracking sugar** | ADR A8 already rules: sugar only if it desugars to explicit selector+equality subscriptions derived from the session map; the explicit subscription remains the contract surface. No new API. **Owner: store/sessions if pursued; dxqa examples stay explicit.** |
| Q23 | **Snapshot-lint extensions L015–L017** (glint-count/screen, CTA-on-non-interactive, raw-slot footer bypass) | QA-layer addition (dxqa gate, `ItemLint` family); owner approval required before they become release blockers. **Owner: dxqa (+items ItemLint).** |
| Q24 | **Ephemeral presence/hover highlights** (M:N) | Already landed shape: SyncRoom presence, render-only, excluded from revision (§3 T4). No change. **Owner: sync (done).** |

### DEFER — needs SlotSpec shape amendment + ack (do not fork)

| # | Proposal | Why deferred |
|---|---|---|
| D1 | `TOOLTIP_STYLE` / `cmd` (CustomModelData) fields on `SlotSpec` | Canonical v1 SlotSpec deliberately omits them (ADR-0002-item-templates T5); pack paths unverified on 26.3. Amendment + ack round required; a parallel items-lane `ItemSpec` type is explicitly not the path. **Owner: items (proposal), coordinator (ack).** |

### REJECT — dumb wrappers / contract bypasses (with rationale)

| # | Proposal | Rejection rationale |
|---|---|---|
| R1 | Stateful class components (instances holding subscriptions/lifecycle/render methods) | Duplicates GuiSession + the session registry — re-imports the I4 desync class; violates §2 pure screen functions. Components are pure placement functions. |
| R2 | HTML-like layout primitives (`div/span/flex` container tree rendering slots) | Identity/diff hazard: §2 requires stable logical keys, never positional identity; `Layout` ASCII masks + named regions already solve slot arithmetic without a container tree. |
| R3 | A `UiSound` facade enum duplicating kind sounds | `ItemKind.SoundSpec` (string keys) is already canonical (§5); a second sound vocabulary forks pitch/meaning discipline (silence on dead input, pitch encodes state). |
| R4 | String-format MiniMessage templates with spliced user data | Injection by construction (ADR-0002-item-templates T1); authored markup and user data are different trust classes (§5). |
| R5 | Per-tick/per-render PAPI wrapper components (`<papi:x>` refreshed every tick) | Tick-thread resolution cost + stale/injection surface; contract cadence is on-open/after-action/timed (§8, premium ref09). See Q21 for the adopted form. |
| R6 | YAML `ConfigMenu` hybrid (menus defined in YAML with action verbs) | Second parallel definition path (premium skeleton prior art, superseded): looks/copy already have homes (templates, lang files, palette); behaviour stays code. Verbatim action-verb registries also widen the click-authority surface. |
| R7 | Sign-input and (v1) Anvil-input components | Sign: hostile UX, skill guidance is avoid. Anvil: MenuType second surface (see R8) plus cursor/ownership hazards disproportionate to v1 scope. Dialog (Q16) is the text-input path; chat-input only as a documented legacy fallback if Dialog is unavailable on target. |
| R8 | MenuType-based screens (anvil/merchant/grindstone via MenuType builders) as a v1 surface | Contracts §3 holder model is chest-first; MenuType screens are a second surface (location-binding gotcha, `InventoryView` binary-compat) requiring their own amendment. Defer post-v1; do not half-land. |
| R9 | Template-owned IO/PAPI/clock/randomness | Purity/threading break (ADR-0002-item-templates T3/T4, §8): templates are deterministic functions of (slice, ctx); IO and time arrive as inputs. |
| R10 | Reopen-per-tick / ticker-driven animated components | Banned by construction (ADR A10/A15): flush never opens; animation state derives from timestamps via throttled slices (Q19). |

## Per-lane implementation assignments

| Lane | Items |
|---|---|
| dxqa | Q1 Header formalization, Q8 Confirm component + test, Q9 Slider, Q11 Tabs, Q17 SearchField (after Q16), Q23 lint extensions proposal |
| items | Q10 ProgressBar templates, Q14 client-resolution pattern doc, Q18 hero gradient template, Q19 shimmer template (with store), Q20 lang loader + completeness, D1 TOOLTIP_STYLE/cmd amendment proposal (verify pack paths first) |
| events | Q15 InputSlot listener path + dupe tests, Q16 Dialog text-input §6 addendum (verify 26.3 Dialog API first) |
| sync | Q4 keyset pinning coverage confirmation |
| store | Q19 throttled-ephemeral slice support for shimmer; Q21 cadence slices for live values |
| sessions/reconciler | none (no lifecycle/render-path changes accepted in this ADR) |

## Consequences / open items

- When `research/qol-haiku` lands: delta-triage its proposals against this
  table (new rows Q25+), keeping ADOPT/ADAPT/REJECT discipline; anything
  accepted there that conflicts with ADR-0001 A1–A18 loses by the priority rule.
- Q15/Q16 are the only accepted items touching the events surface; both stay
  inside §6's default-deny model (InputSlot is the sole un-cancel path; Dialog
  callbacks are generation-checked like async loads, D3).
- No code changes land from this ADR alone; each row lands via its owning lane
  with tests in the owning suite + dxqa example coverage where user-visible.

## Delta triage — Haiku QoL report (landed post-draft, 2026-12-30)

Source: shared `research/qol-haiku` digest (Haiku 5.5 xhigh; full verbatim held
by coordinator). Anti-wrapper tests T1–T8 adopted as the standing evaluation
standard for every row below (rename/escapability/second-vocabulary/save-rate/
lifecycle-smuggle/guessability/headless-testability/amendment discipline).
No Haiku item is accepted by implication; each row states its verdict.

| # | Haiku item | Verdict + contract fit |
|---|---|---|
| Q25 | M1 stale-flush dirty-mark (reconciler) | **ACCEPTED — reported CLOSED by reconciler lane** (superseded flush re-marks dirty/queues, bounded retries, no API change). dxqa records owner-reported closure; coordinator verify follows testCompile restoration. |
| Q26 | M2 navigate paints after completeOpen (sessions) | **ACCEPTED — reported CLOSED by sessions lane** (production SessionManager paints initial RenderPlan; harness parity to be confirmed at final verify). |
| Q27 | M3 GuiBinder (session-bound store→view subscription) | **ADAPT-ACCEPT.** Fits v1 only as composition of primitives: selector+equality subscription, tick-coalesced flush, auto-unsubscribe on session dispose derived from the session registry (no parallel registry — I4). Closes the confirmed `noGuiSubscriptions` production gap. Owner: sessions (+sync adapters). |
| Q28 | M8 headless preview/snapshot harness, production-parity paths, patch/allocation counters | **ADAPT-ACCEPT.** dxqa `FakeGuiRuntime` is the dx-side harness; production parity is exactly M2/Q26 (harness must not flush where production doesn't). Counters: reconciler bailout metrics already first-class (§2). No new deps. Owner: dxqa + sessions. |
| Q29 | M5 pure SlotSpec template factories + board variants | **CONFIRMED already adjudicated/landed** (ADR-0002-item-templates + `item.BoardCells`). Loud factory-boundary validation: amount 1..99 at SlotSpec construction (landed), lore ≤8/CTA-last via `ItemLint` + builders; amount==number asserted in golden tests. |
| Q30 | M6 component kit v1 pure fns (Button/Toggle/ProgressBar/Chip/Empty/Loading/Error → `List<SlotSpec>`) | **ADAPT-ACCEPT with signature correction:** components return placements (`Placed` = spec+binding) or place into the plan builder — a bare `List<SlotSpec>` loses click semantics (bindings are behaviour, §2/§5). Button/Toggle/ProgressBar/Empty/Loading/Error map to Q5–Q7/Q10; **Chip (small label pill) is new — dxqa.** No lifecycle (T5). |
| Q31 | S10 PaginatedList + T5 selector helper | **ACCEPTED — landed** (Q3/Q4; caller passes sorted slice, no sort/filter absorption in the component). sync to confirm cursor-pinning coverage (Q4). |
| Q32 | S11 SyncRoom optimistic intent helper (exact-snapshot rollback by mutation id) | **ADAPT-ACCEPT:** pure apply/revert preview only; must refuse irreversible ops (contract §3 C9: no optimistic prediction for irreversible ops). Owner: sync. |
| Q33 | S12 threading helpers `onEntity/onRegion/onGlobal` (misuse visible by name, surface cancellation) | **ADAPT-ACCEPT** as naming discipline over existing schedulers (§8 already bans cross-use; `PaperEntityTickScheduler.forPlayer` currently has no production caller — wire via Q27 or remove, sessions/store to confirm). Owner: sessions + store. |
| Q34 | S14 MessageCatalog lang seam (typed keys, catalog = only MiniMessage assembly point) | **ADAPT-ACCEPT** = Q20 strengthened: templates locale-blind, lookup only through catalog, `Placeholder.unparsed` only. Owner: items. |
| Q35 | N15 Dialog templates (Confirm/TextInput) | **GATED** (digest: Dialog.create/TextDialogInput exist in 26.3 sources; display receiver unverified). Remains gated on jar verification + Q16 §6 addendum. Owner: events. |
| Q36 | N16 SlotSpec interning + diff memo cache | **GATED on measurement only** (bounded, session-scoped, never global mutable). Perf budgets in digest are advisory until M8/Q28 baseline measured, then ratify. Owner: reconciler (measure first). |

### Closure statements (explicit, per coordinator integrate gate)

- **M4 ClickCtx/Binding unification — CLOSED in-tree, one stale test reference remains.**
  Verified 2026-12-30: `dev.reactgui.event.SlotBinding` and `dev.reactgui.event.ClickCtx`
  no longer exist; the single contract is `dev.reactgui.ClickCtx` + `dev.reactgui.Binding`
  (pass-through fields moved onto Binding), implemented by `event.BukkitClickCtx` and
  dispatched by `EventContainmentListener`; dx/panvas/example code already speaks only
  the unified types. **Adjudication:** unification direction = dx types win (they are the
  §2/§6 contract vocabulary); deprecation window = **zero-length in-tree** (no external
  consumers in this repo; breaking change recorded here per T8). Remaining action is
  mechanical: sync's `RealContractBindingTest` still imports the deleted
  `event.SlotBinding` — sync lane migrates it to `dev.reactgui.Binding` (this stale
  reference is one of the two testCompile breakages, see `impl/dxqa-integrate`).
  Owner: events+reconciler (done in main), sync (test migration).
- **M7 retained-key submit TTL — semantics DECIDED, parameters RATIFIED
  2026-12-30 by coordinator** (events proposal: shared `impl/m7-ttl-proposal`).
  Haiku CONFIRMED: release-on-completion (dxqa `SubmitGuard` finally-release; events
  `submitOnce` same shape today) destroys Stripe-style replay safety across ambiguous
  failure — a retry after a post-charge throw must replay the stored outcome, not
  re-execute. **Decision:** retained-key TTL semantics adopted for ADR-0003 idempotency:
  completed keys are remembered for a bounded TTL per aggregate and replay the stored
  outcome (receipt-only callbacks per D3, never re-execution, never wedged).
  **Ratified parameters** (storage owner = the executing aggregate, never `ClickCtx`;
  monotonic injected clock only, never wall-clock):
  - *SyncRoom outcomes:* absolute TTL **30 min** from store time (replay does not
    extend), cap **4096 entries/room**, access-order LRU eldest-eviction + lazy
    expiry purge on access paths. Owner: sync (incl. room-drop-at-close rule).
  - *SubmitGuard completed keys:* absolute TTL **5 min**, keyed **(viewer, key)**
    explicitly, cap **4096 global**, LRU + lazy purge. Within TTL a retry is
    absorbed/replayed (returns false; receipt refresh is the handler's job from
    aggregate state per D3) and never re-executes; after TTL/eviction re-execution
    is allowed and must be observable (log/counter). In-flight semantics unchanged.
  - *Survival:* both aggregates' keys survive quit/relog/dispose within TTL;
    no generation scoping for outcome retention. Eviction only by TTL/cap.
  - *Persistence:* out of scope for v1 — irreversible operations belong to a
    persisted aggregate; ReactGUI in-memory TTLs are never the financial authority.
  **Rejected:** sliding TTL, global singleton outcome store, session-scoped keys,
  unbounded map. The I1 regression must assert replay-not-reexecute within TTL and
  re-execute after TTL (fake clock). Owners: events (`SubmitGuard`), sync
  (`SyncRoom`); dxqa records. SubmitGuard half implemented by dxqa under
  transfer task s2-m7-submitguard-impl-transfer (shared `impl/m7-submitguard`);
  SyncRoom half with sync. (Numbering: this ADR renumbered ADR-0002 → ADR-0003
  at integrate, 2026-12-30; the ADR-0002 series remains item-templates /
  panvas-integration / clickctx-binding-unification pending coordinator renumber.)
- **S13 hide-extras audit — mapping complete in-tree; loud-fail split recorded.**
  Verified: `ItemFactoryContractTest` asserts all 10 default names map to
  `DataComponentTypes` fields (source scan + compile resolution) — regression fails
  loudly in CI. Runtime behavior for *unknown* custom names in `ItemFactory` is
  currently silent-skip (`knownComponentType` default → null); digest requires loud
  failure — items/reconciler to decide: throw on unmapped in dev/test mode vs keep
  skip for forward-compat names. Pinned default-set ownership: items (open policy).
- **S9 single token table — palette CLOSED, sound/cooldown numbers code-owned.**
  `Palette` code + `palette.yml` parity test is the single palette table (landed).
  Sound/cooldown numbers live only in `ItemKind` (code); skill-bundle numbers are
  reference material and never restate into code (skills disagree → code wins,
  ADR-0001 skill-table rule). No action beyond keeping parity tests green.

### Haiku rejects confirmed (aligned with R1–R10 / A1–A18)

YAML/JSON menu builders, annotation/reflection slot registration, generic two-way
data binding, CSS-like styling cascade, title/name routing, reopen-to-refresh,
global singleton store/service locator, `%string%` PAPI templates, unthrottled
per-click sounds, async callbacks mutating inventory directly (receipt-only,
named `onReceipt`), fluent mega-builder as core model (builders only as edge
adapters — `ItemBuilder` is exactly that), Dialog-everything, live-reload/HMR in
production, per-viewer caches keyed by `Player` object. Recorded as **R11–R13**
additions to the reject table above (mega-builder-as-core, two-way binding,
annotation registration); the rest restate existing R-rows/A-rows and need no
new rationale.

## Sources

Shared: `research/qol-haiku` (absent at draft time; landed post-draft, see Delta triage), `decisions/item-templates-feature`,
`decisions/package-layout-and-pom-ownership`, `contracts/api-v1` (§1–§10);
`docs/decisions/ADR-0001` (A8/A10/A13–A15), `ADR-0002-item-templates` (T1–T7, open items),
`ADR-0002-panvas-integration`; skills: premium refs 02/03/04/05/06/08/09/10/12,
gui-skill refs 03/04/05/06/07 (via `research/skills-seed`); dxqa lane research
(`research/dxqa`, `research/dxqa-impl`, `impl/dxqa-integrate`).

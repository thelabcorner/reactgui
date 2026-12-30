# ADR-0001 — ReactGUI public API and sync model

- **Status:** Accepted (frozen v1), 2026-12-30
- **Supersedes:** nothing. **Amended by:** ADR-0002+ only.
- **Normative contract:** shared state `contracts/api-v1` (this swarm). This ADR records
  *why*; the contract records *what*. On conflict, correctness-under-races wins (see Priority).
- **Inputs:** eight research lanes published to shared state — `research/store`,
  `research/dxqa`, `research/events`, `research/panvas`, `research/sync`,
  `research/sessions`, `research/items`, `research/reconciler` — plus
  `research/coordinator-evidence`. All eight completed; summaries below are from those
  lanes, not re-derived. Disputes between lanes were resolved by the priority rule.

## Priority rule

**correctness-under-races > elegance > brevity**, then shipped precedent, then opinion.
Every rejected alternative below lost on the first applicable tier; most were not close.

## Context

Comet today has a 28-line one-shot menu (`CometMenu.java:15-27`: owner-UUID + LEFT-only +
never-cleared `pending`, deferred via the *global* Bukkit scheduler, no refresh path, no
reconciler) and ClubKenoX has a proven-but-polling monolith (per-second global tick,
per-screen modulo reloads, whole-slot rewrites) with two documented production incidents
(I3 stale items fixed by polling; I4 Hub→Live board freeze from a parallel viewer registry
cleaned up by the wrong screen's close event). The framework must serve both, plus future
multi-viewer boards, without re-importing either failure mode. Paper 26.3 facts relied on
(jar-verified in lanes): `InventoryView` is per-player; `CraftInventory.setItem` only
copies (no packet); delivery is next-tick `broadcastChanges`/`matches()` diffing;
opening B over A fires A's close synchronously mid-`openInventory`; EntityScheduler is
the Folia-correct vehicle (`run` returns null if retired; delay ≥1 tick).

## Decision (summary — contract is normative)

1. **Store.** Per-aggregate `ObservableStore<S>` over immutable snapshots:
   `snapshot()/revision()/publish/batch/subscribe(selector, equality)`. Publish *after*
   the underlying transaction commits; rollback ⇒ no publish (fail-closed). Level-triggered
   equality gate at flush; burst coalescing to ≤1 render/session, O(1) memory; lanes:
   normal next-tick, urgent entity-thread-only flush, throttled ephemeral ≥200 ms
   latest-wins. Time values derived at render from absolute timestamps, never accumulators.
2. **Render/reconcile.** Screens are pure functions `(state, ctx) → RenderPlan{List<SlotSpec>,
   Map<slot,Binding>}`; title fixed per screen generation. Immutable `SlotSpec` record
   (stable logical key, material, amount, name, lore, glint, model/style keys, hidden set);
   structural equality **including amount**. Commit applies changed slots only via
   top-`Inventory.setItem` on the entity thread; actions diffed alongside specs; factory
   cache keyed by spec, clone-on-return. Flush never opens/closes/`updateInventory()`s.
3. **Topologies.** T1 1:1 private is default; T3 1:N derived broadcast (per-viewer
   replicas of one shared model) is the live-board default; T2 shared-instance only for
   deliberately byte-identical containers; T4 M:N only behind the `SyncRoom` intent API
   (single serialization point, per-cell lease/OCC/append/presence policies, enumerated
   rejections, `(actor,idempotencyKey)` uniqueness, undo-as-compensating-intent);
   T5 interest-scoped subscriptions (snapshot@rev → delta → resync-on-gap). One registry:
   the session map. All viewer/roster sets are *derived* from it; parallel registries forbidden.
4. **Sessions/navigation.** One `Map<UUID,GuiSession>`; session holds UUID only, generation,
   current screen, pending screen, transitioning flag, bounded factory back-stack (12),
   ticker, loadSeq. Navigate: bump generation *now* (invalidates everything outstanding),
   retire predecessor, schedule on the **entity scheduler**, re-fetch the session (never
   capture it), revalidate, swap `current` in the deferred task, `transitioning` set only
   around `openInventory`. Cancelled open (`view == null`) disposes fail-closed. Close
   handling (MONITOR): dispose iff closing holder *is* `current` and not transitioning;
   `Reason` is telemetry, never a correctness key. ESC during the deferral aborts the
   pending navigation. Async loads and purchase callbacks carry (token, loadSeq); stale ⇒
   dropped (chat receipts may still fire if online). Teleport does not close (26.3 fires
   no close) — location-bound clicks revalidate.
5. **Items.** One pure `render(ItemSpec) → ItemStack` on the DataComponent path only
   (`ITEM_NAME` only, `LORE`, `ENCHANTMENT_GLINT_OVERRIDE`, `TOOLTIP_DISPLAY` hide-extras
   default-10, `ITEM_MODEL`; `TOOLTIP_STYLE` deferred until pack paths are client-verified;
   `CUSTOM_MODEL_DATA` legacy-pack only). Amount is display legibility (1..99 clamp;
   board cells amount = number) and is *in* spec equality — never game state read back.
   PDC icon mark is a sweeper detector, never dispatch authority (holder + slot→binding map is).
   Taxonomy kinds carry sound+cooldown defaults; one glint meaning per screen.
6. **Events.** Single listener. Click/drag: holder gate `getHolder(false)` → cancel first
   (LOWEST, `ignoreCancelled=false`) → raw-slot classification → LOCKED bottom deny →
   allow-list dispatch (default `{LEFT}`; per-binding accepts explicit) with deny-set
   belt-and-braces (number-key, offhand −1, drop/ctrl-drop, double-click collect,
   creative/middle clone, bundles, UNKNOWN, border/outside) → per-player 65 ms burst
   throttle + per-slot cooldowns (NAV 120 / BUTTON·CLOSE 150 / TOGGLE 200 / DISABLED 400 /
   CONFIRM 700 ms) → next-tick revalidated invocation. Drags: cancel if any raw slot touches
   top (a bottom-started drag still paints top); LOCKED cancels all drags while open.
   `ClickCtx.submit(idempotencyKey, fn)`: once-per-key, pending reset in `finally`.
   **Contained failure, split by phase:** click-*handler* exceptions are caught at the
   boundary (log gui·slot·player, actionbar, error sound, screen stays open/consistent —
   the click was already cancelled, nothing mutated); *render/flush* exceptions abort the
   flush and close that session fail-closed (a stale actionable screen is worse than a
   closed one), isolated per session in T3/T4/T5.
7. **Panvas seam.** Vendor verbatim (package rename only) the six pure-JDK files
   (Direction, Bounds, Viewport, Canvas, SparseCanvas, PanvasPlan) + their 53 offline
   tests from SpyglassChillums. Seam = `Canvas<T>.at(x,y)` (O(1)) and
   `PanvasPlan.of(viewport, bounds, step, hasBack) → List<Tile>` (one tile per slot).
   A thin Comet adapter maps Tiles onto Layout regions and the events contract; pan = LEFT
   by default, SHIFT_LEFT page-pan is a per-screen opt-in (default off). Pin stays Paper
   26.3.build.278 (Spyglass's 277 diff is compile-verified at implementation time).
8. **Threading.** Async/single-writer worker computes plain immutable DTOs (no
   Player/Inventory/ItemStack) and publishes; the only off-thread effects are reference
   swap + dirty flag + scheduler call. Entity thread (`player.getScheduler()`, delay ≥1)
   owns render/apply/open/close/sound/PAPI. RegionScheduler never for entities;
   BukkitScheduler banned from the GUI path; AsyncScheduler for independent reads only.
   Framework marshals publishes — callers never touch Bukkit state off-thread, and never
   block waiting for a flush.
9. **QA gate.** Four canonical examples are regression fixtures (LiveBoard T3,
   TicketResult T1, ManyToManyDemo T4-shaped fan-in/out, DynamicList async-paged).
   Incidents I1–I5 map to named harness tests; shipped screens must pass premium §12
   checklist verbatim, contrast ≥4.5 for text tokens, lint ERROR = block, idempotency and
   pass-through-return are release blockers. MockBukkit on 26.3 is *unverified* — event
   sims fall back to the disposable test server, never production.

## Rejected alternatives (with rationale)

| # | Alternative | Rejected because |
|---|---|---|
| A1 | gui-skill template as base (`render(viewer)` mutates Inventory; `Reason.OPEN_NEW` purges session) | Inventory-as-state makes reentrancy the model; OPEN_NEW historically misreported as PLAYER and fires before B's open confirms (sessions F1/F2). Correctness-under-races: loses outright. |
| A2 | Premium framework verbatim (class-per-screen, `refreshTicks()` polling, per-screen manual state) | Polling is the I3 ntroducer; ref11 admits shared screens unsolved — ClubKenoX filled that gap with the parallel set that froze (I4). Adopt its kernel (transitioning, deferred+revalidated nav, `shown[]` diff, DataComponent builder, canonical footer), supersede its ergonomics. |
| A3 | Premium default accepts `{LEFT,RIGHT,SHIFT_LEFT,SHIFT_RIGHT}` | Shift over top/bottom is a dupe vector (events matrix rows 3–4); Comet concepts + shipped CometMenu are LEFT-only. Allow-list default `{LEFT}`, explicit per-binding opt-in instead. |
| A4 | Imported-01 HIGHEST-priority click handler with pass-through un-cancel as the norm | Un-cancelling at the perimeter re-opens the window premium's cancel-first exists to close; pass-through becomes the *only* un-cancel path (InputSlot), none in v1 screens. LOWEST deny-first chosen; HIGHEST re-deny remains acceptable only if a second listener is ever added — then pin it in an ADR amendment. |
| A5 | Swap `current` at schedule time (ClubKenoX current behaviour) | ESC during deferral is then ignored and the new screen opens anyway (sessions D1); premium semantics (swap in deferred task, ESC aborts) make the registry truthful at every instant. Generation is still bumped at navigate-call, so staleness is invalidated immediately either way. |
| A6 | Keep-previous-screen on cancelled open (premium template) | Fiction: F1 already closed the previous container server-side, so "previous still current" desyncs registry from view. Dispose fail-closed; player reopens by command. |
| A7 | One root store for everything | Blast radius: any commit dirties every slice; selector cost per publish grows with unrelated state. Per-aggregate stores (Player/Queue/Board…) bound invalidation (store U1 resolved). |
| A8 | Signal auto-tracking only (no explicit selector subscriptions) | Elegance over auditability: auto-tracked reads hide *which* slice invalidated a screen, making burst/equality tests and backpressure unprovable. Auto-tracking may exist as sugar, but it must desugar to explicit selector+equality subscriptions **derived from the session map** — the contract surface is the explicit subscription (dxqa §stateModel resolved this way). |
| A9 | `isSimilar` (or reference equality on fresh stacks) as slot diff | `isSimilar` ignores amount — board numbers *are* amounts, so a number-only change would silently not patch (reconciler §2 trap). Fresh-stack `===` never bails (KenoMenu rebuilds every refresh). Structural `SlotSpec` equality including amount is the only correct cheap gate. |
| A10 | Reopen-to-refresh / `updateInventory()` per tick / raw SetSlot packets | Full OpenScreen+SetContent churn, cursor loss, close/open races (I4 class); `updateInventory()` is `sendAllDataToRemote()` full resync; raw packets desync StateID bookkeeping and trigger full resync on next click. Recovery-only, never routine. |
| A11 | Shared-instance Inventory (T2) as the multi-viewer default | Legal in Bukkit, wrong as default: no per-viewer derivation/privacy/localization, ownerless holder, `close()` kills all viewers, cross-region Folia hazard. Canonical multi-viewer shape is T3 per-viewer replicas. |
| A12 | Last-writer-wins / client-clock ordering for M:N | Silent overwrite is the corruption T4 exists to prevent; phase races (cashout vs crash) must resolve by commit seq, never wall-clock guessing (sync C1/C4). |
| A13 | Panvas wholesale (Panvas/Menu/GuiStyle/MenuListener/LoreWrap) or seam-only mirror interfaces | Wholesale imports Spyglass singleton + AnvilGUI coupling and collides with canonical footer/palette/LEFT-only (panvas lane conflicts); mirror interfaces re-declare six tested files to save a copy. Vendor the pure layer, replace the adapter — the delimited-layer verdict. Dock row becomes a Layout region; canonical footer wins on paged screens. |
| A14 | ItemMeta/`setDisplayName(String)`/int `CUSTOM_MODEL_DATA` icons | Deprecated/cloning on 26.3; `CUSTOM_NAME` wins over `ITEM_NAME` if both set (anvil-editable leak). DataComponent path only; ItemMeta only behind a future commissioned multi-version factory. |
| A15 | Global tick loop / per-screen tickers as the invalidation model (Keno `onSecondTick`, premium `refreshTicks`) | Polling masks missing invalidation (I3), scales O(screens×ticks), and cannot express slice equality (a ticking ELO that changed nothing still renders). Commit-driven dirty-marking + coalesced flush replaces both; domain timers that *produce* state stay as single publishers, screens never poll. |
| A16 | Edge-triggered settle/invalidate state machines | Wedged twice in production (settle-on-count-change, memory-only `pausedAt` → +57-year resume). Level-triggered equality at flush cannot wedge: A→B→A renders zero times and is correct. |
| A17 | Handler-exception ⇒ close screen (unified fail-close) | Over-broad: a contained handler throw mutated nothing (click already cancelled, `submit` transactional with finally-reset), so closing punishes the player for a bug we logged. Fail-close is reserved for render/flush failure, where stale actionable state is the hazard. The phase split is deliberate. |
| A18 | Bukkit global scheduler in the GUI path (CometMenu/ClubKenoX status quo) | Folia-illegal and one hop per event (no coalescing). EntityScheduler collapses to main thread on Paper, so there is no Paper-only excuse; written once to the Folia contract. |

## Skill-derived requirements (explicit provenance)

Per the coordinator's seeded inventory (`research/skills-seed` v1: premium bundle 55 files
incl. refs 01–14 + framework + `contrast.py`/`lint_gui_config.py`; gui-skill bundle 17
files incl. refs 01–07 + templates/framework, both already extracted under
`agent-skills-imported/`), the following contract clauses are *skill-derived requirements*,
not lane inventions. Each is normative in `contracts/api-v1`:

| Requirement | Source | Where it lands |
|---|---|---|
| Default-deny click/drag matrix (shift, double-collect, number/offhand/drop/creative/bundle/UNKNOWN, bottom-started drags), cancel-before-logic, `getHolder(false)`, raw-slot routing | premium 01 §§2/8; gui-skill 01 §3 (8 vectors + production handler) | Events §6 of contract; ADR A3/A4 |
| Per-item cooldowns (NAV 120/BUTTON 150/TOGGLE 200/DISABLED 400/CONFIRM 700 ms) + contained handler failure (log gui·slot·player, actionbar, keep screen) | premium 01 §9, `ItemKind`/`Gui.java:141-158` | Events §6; ADR decision 6 |
| 65 ms per-player click throttle; pass-through slot contract (`isPassThroughSlot`/`canAccept`/return-on-close) as the only un-cancel path | gui-skill 01 §3/§8; premium 01 §8 pass-through line | Events §6 (InputSlot-only) |
| Transitioning flag, deferred+revalidated navigation, back-stack of factories, UUID sessions, ICON_MARK sweeper, canonical footer 45/46/49/52/53, PagedGui dim-at-ends/hide-single-page | premium 01 §§1–3, framework `GuiManager`/`GuiListener`/`PagedGui` | Sessions §4; Topology §3; Items §5 |
| 24-role item taxonomy (kinds derive sound/cooldown/CTA rules; DISABLED requires reason; one glint meaning) | gui-skill refs 05 (taxonomy) + premium 08-item-taxonomy | Items §5 |
| Typography/colour: palette tokens only, name ≤24/lore bounds, CTA last, no `!`/ALL-CAPS/emoji/raw hex, italic-off lore, `ITEM_NAME` over `CUSTOM_NAME` | premium 03/04/05/12 (L001–L014), gui-skill 03/04 | Items §5; QA §9 |
| Contrast gate (text tokens ≥4.5 on tooltip `#100010`; `faint` decor-exempt by name), lint over rendered snapshots + palette parity test | premium 05/12, `scripts/contrast.py` + `lint_gui_config.py` (both verified runnable, exit codes in dxqa lane) | QA §9 |
| QA release gate: premium ref12 checklist verbatim as PR template, 20 golden rules, rubric ≥85; safety unticked / lint ERROR / non-idempotent purchase / unreturned pass-through = BLOCK | premium 10/12, ref06 §8 rubric | QA §9 |
| Async safety/tick budgets (build+render ≤1 ms/54 slots, ≤0.5 ms/viewer/refresh, no `join()` on tick thread, generation-dropped stale loads) | premium 01 §6; gui-skill 01 §6 | Threading §8; Store §1 |
| Lifecycle/leak catalogue (no Player-keyed maps, ticker cancelled on close/quit, one listener, close-all on disable, no `/reload` support) | premium 01 §7; gui-skill 01 §6 | Sessions §4; ADR A15 |

Where a skill requirement conflicts with a lane proposal, the lane proposal was rejected
(A1–A4, A13–A14 record the two big ones: gui-skill's OPEN_NEW/render-mutates-inventory and
premium's shift-accepts default). Remaining skill material not lifted (ConfigMenu second
path, `%papi%` string templates, raw-hex examples, gui-skill imperative footer slots) is
rejected in the dxqa lane verdict and not re-decided here.

## Consequences

- Implementation lanes may not re-litigate A1–A18 without a superseding ADR.
- CometMenu's `pending` latch, LEFT-only kernel and shutdown-close survive as *instances*
  of this contract (pending → `inFlightGen` + `submit` finally-reset; screens stop being
  one-shot). ClubKenoX migration = delete tick hooks into store subscriptions, adopt diffs,
  token-gate `closeNow`/purchase callbacks (sessions R1–R4 checklist).
- Open owner policies are *recorded*, not blocking v1: Panvas copy licence confirmation
  (same-owner sibling, no LICENSE/git upstream — internal reuse assumed, owner confirms);
  palette = premium tokens (Keno TEXT→muted, Keno MUTED→faint; CometMenu hexes legacy);
  urgent-flush call sites enumerated narrowly (paint-before-successor only); revision is
  in-memory with restart fail-closed on financial slices (unknown ⇒ deny, as today);
  MockBukkit availability unverified (test-server fallback); `TOOLTIP_STYLE` paths
  unverified (deferred); picker-Continue glint exception **dropped** (one glint meaning
  per screen); T4 real-cursor transfer deferred — intent-only buttons default (sync §6.2).
- Verification before any parity claim: example fixtures + I1–I5 harness + session
  state-machine tests T1–T10 (sessions §6), on disposable test servers only.

## Sources

Shared lanes above (primary). Paper 26.3 javadoc/server bytecode via lanes' javap audits.
Local code: `CometMenu.java:15-27`, `PermissionSync.java:87-101` (selector+equality
precedent), `ReviewStore` tx/immutable records, ClubKenoX `KenoMenu.java` (Hub→Live
incidents, derived-viewer fix), SpyglassChillums `gui/panvas` + `Menu.adopt`.

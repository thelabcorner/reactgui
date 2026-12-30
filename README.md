# ReactGUI

A correctness-first chest-GUI framework for Paper 26.3 (Java 25, Folia-ready).
Decisions: `docs/decisions/ADR-0001-api-and-sync-model.md` (frozen v1 contract;
rejected alternatives A1–A18 recorded there).

## Philosophy

- **Correctness under races first.** The framework exists because two production
  failure modes kept recurring in predecessor code: parallel viewer registries
  desyncing from sessions (the ClubKenoX live-board freeze, incident I4), and
  screens going stale because refresh was a per-screen tick poll (I3). Both are
  made structural here: the session map is the *only* viewer registry, and
  invalidation is commit-driven, never polled.
- **Screens are pure functions.** A screen renders `(snapshotSlice, sessionState, ctx)
  -> RenderPlan` (specs + bindings). Render touches no `Inventory`; user code never
  calls `openInventory`/`setItem`. The reconciler diffs `SlotSpec` equality
  (including amount) and writes changed slots only — reopen-per-tick cannot happen.
- **State has three scopes.** Shared slices come from per-aggregate immutable
  `ObservableStore`s (publish only after the underlying transaction commits);
  per-viewer view state lives in the session; settled records are snapshot props
  that subscribe to nothing.
- **Default-deny input.** One listener cancels first, then allow-list dispatches
  (default `{LEFT}`). Handler exceptions are contained (screen stays open);
  render/flush exceptions fail closed for that session only.
- **Premium look, enforced.** One palette (`reactgui/palette.yml`, parity-tested
  against code), one accent, one glint meaning, CTA lore last, contrast ≥ 4.5:1
  for text tokens — gated by tests, not by convention.

## Quickstart

Build (machine rule: CPU-heavy builds go through the BuildGovernor queue):

```powershell
& 'C:\Program Files\BuildGovernor\buildq.exe' mvn clean verify
```

A screen is a pure function returning a `RenderPlan`. Canonical board cells come
from the item templates; chrome (canonical footer slots) from `dev.reactgui.dx`:

```java
import dev.reactgui.*;
import dev.reactgui.dx.*;
import dev.reactgui.item.BoardCells;
import org.bukkit.Material;

public static RenderPlan boardView(DrawState draw, Set<Integer> ownSpots) {
    RenderPlan.Builder plan = RenderPlan.builder(6, Texts.title("Live draw #" + draw.id()));
    plan.place(8, Chrome.closeSpec(), Binding.of(ItemKind.CLOSE, ClickCtx::close));

    Set<Integer> revealed = draw.revealedSet();
    for (int n = 1; n <= BoardCells.BOARD_NUMBERS; n++) {
        SlotSpec cell = BoardCells.spec(n, BoardCells.Phase.LIVE,
                ownSpots.contains(n), revealed.contains(n));
        plan.place(BoardCellTemplates.slotFor(n), cell);
    }
    return plan.build();
}
```

Publish state on your aggregate store; subscribed sessions re-render on their
entity thread and the reconciler patches changed slots only:

```
  tx commit ──► store.publish(snapshot')          (volatile swap, revision+1)
     │
     ├─ selector+equality marks sessions dirty    (A→B→A renders zero times)
     ▼
  entity scheduler (next tick, coalesced ≤1 flush/session)
     │
     ├─ render pure screen fn ─► RenderPlan ─► SlotSpec diff vs shown[]
     ▼
  Inventory.setItem(changed slots only)  ──►  client SetSlot packets
```

Navigation is deferred one entity-tick, generation-checked, and swaps the
session's current screen inside the deferred task — an ESC during deferral
aborts it (no resurrection), and a stale close event from the predecessor
screen is a no-op for the successor.

## Topologies (contracts §3)

| # | Shape | Use when | Registry |
|---|-------|----------|----------|
| T1 | 1:1 private | default; per-player screens, snapshot props | session map |
| T2 | 1:N identical shared instance | byte-identical container for all viewers | `inventory.getViewers()` |
| T3 | 1:N derived broadcast ★ | live boards: one shared model, per-viewer replicas (own-spots merged at render) | **derived from session map** |
| T4 | M:N synchronized interactive | shared mutable cells behind the `SyncRoom` intent API (OCC/lease/append/presence, enumerated rejections) | session map + room roster (derived) |
| T5 | interest-scoped | subscriptions with slice/filter/cadence; snapshot@rev → delta → resync-on-gap | session map + subscriptions |

Never: parallel viewer registries, shared inventory needing per-viewer
derivation, title/name matching, un-cancelled clicks, reopen-per-tick.

## Components & QoL guide

Decisions: `docs/decisions/ADR-0003-components-qol.md` (accepted; Haiku QoL delta
triaged as Q25–Q36 — no proposal accepted by implication). The model in one line:
a component is a **pure placement function** returning `Placed(SlotSpec, Binding)`
or batch placements into a `RenderPlan` builder. It owns no inventory, no
subscription, and no lifecycle; components compose the three frozen layers
(store subscriptions → pure screen functions → item templates) and never fork
them. Landed today:

| Layer | Landed | Guide |
|---|---|---|
| Item templates (`dev.reactgui.item`) | `NameTemplate`/`LoreTemplate`/`ItemTemplate` pure fns, palette-only, user data via `Placeholder.unparsed` only; canonical `BoardCells` (derive + 7 variants, tiles, legend) | ADR-0002-item-templates |
| Chrome (`dev.reactgui.dx`) | `Layout` ASCII masks+regions, `ItemBuilder`, canonical footer/paged footer (Back45/Prev46/Indicator49/Next52/Close53), loading/empty/error cards, Toggle, Stepper | ADR-0003 Q1–Q7 |
| Examples (`dev.reactgui.example`) | Hub, LiveBoard (T3), TicketResult (T1), MarkerDemo (M:N intents), DynamicList — all consume templates, no hand-built stacks | `DxExamplesTest` |
| Submitted actions | `SubmitGuard` retained-key TTL: 5 min absolute per (viewer,key), cap 4096 LRU + lazy purge, monotonic injectable clock; retry within TTL replays (never re-executes), post-TTL re-execution observable via `expiredReexecutionCount()` | ADR-0003 M7 (ratified) |

Triaged follow-ups (per-lane assignments in ADR-0003): Confirm/Slider/Tabs/Header
(dxqa), ProgressBar/hero-gradient/shimmer/lang-loader (items), InputSlot +
Dialog text input (events, §6 addendum), GuiBinder wiring (sessions/sync).
Rejected wrappers (stateful class components, HTML-like containers, YAML menu
builders, per-tick PAPI, reopen-to-refresh) are recorded with rationale in
ADR-0003 R1–R13 — anti-wrapper tests T1–T8 are the standing criteria.

## Examples (living fixtures)

`dev.reactgui.example` + `DxExamplesTest` (headless runtime, same semantics):

- `HubScreen` — navigation root; the Hub→Live→Hub→Live freeze regression.
- `LiveBoardScreen` — T3 live board (per-viewer spots, countdown/reveal/settled).
- `TicketResultScreen` — T1 snapshot result (payout header, golden board table).
- `MarkerDemo` — M:N shared-marker demo on `SyncRoom` intents.
- `DynamicListScreen` — async paginated list (skeleton/empty/error, generation guard).

## Layout

```
dev.reactgui.store        ObservableStore, selectors, tick scheduling
dev.reactgui.gui          sessions, navigation, reconciler, ItemFactory (§5)
dev.reactgui.event        single default-deny listener, click/drag policy, containment
dev.reactgui.sync.binding topologies T1–T5, SyncRoom intents (ApplyResult in dev.reactgui.sync)
dev.reactgui.item         item/name/lore templates; BoardCells canonical board specs
dev.reactgui.panvas       vendored pure Panvas layer + adapter (see LICENSE note)
dev.reactgui.dx           builder ergonomics + shared chrome (Layout, Chrome, ItemBuilder)
dev.reactgui.example      reference screens (double as regression fixtures)
validation/mineflayer     disposable live-validation harness (bots + boot script)
```

## QA gates

- `mvn clean verify` — full suite (**271 tests, BUILD SUCCESS** at final gate,
  2026-12-30; 202 at poc gate — history preserved in `docs/regression-matrix.md`).
- Premium evidence: contrast `python scripts/contrast.py --palette src/main/resources/reactgui/palette.yml`
  exits 0 (text tokens ≥ 4.5:1 on tooltip `#100010`, AAA ≥ 7.4:1 in practice;
  `ink` on chest; `faint` decor-exempt by name) with an in-Java mirror +
  palette code↔yml parity test (`PaletteContrastTest`), snapshot lint over
  rendered plans (no legacy codes/`!`/ALL-CAPS, lore ≤ 8), and `ItemLint`
  template rules. The ref12 checklist is the PR template; rubric ≥ 85 remains
  a manual human release gate (not automated — recorded honestly in the matrix).
- Regression completeness vs sessions T1–T10 and incidents I1–I5:
  `docs/regression-matrix.md` (final addendum: 271 breakdown + D1 resolved).
  Live-server path (test servers only, never production): `docs/live-validation.md`.

## Mineflayer validation

Path: `docs/live-validation.md` (describe-only procedure) + harness in
`validation/mineflayer/` (`boot-disposable.ps1`, `bots/gate-probe.js`, example
plugin). Disposable loopback copies only — **never `:25581`, never production**.
Latest matrix (`validation/mineflayer/results/gate-matrix.md`, merged record in
shared `impl/mineflayer-gate-final`): vehicle 1.21.11 (774) via ViaBackwards
5.12.0 primary, 26.1 (775) secondary, **native 26.3 BLOCKED** (no generated
definitions in minecraft-data 3.120.0). Verdicts rest on server-side RGX log
evidence: (a) burst/no-reopen **PASS**, (b) Hub→Live toggle **BLOCKED** as
scripted (bot window-tracking; I4 mechanism PASS-evidenced via (c)), (c) late
joiner **PASS**, (d) ticket amounts **PASS** (probe board; full-45 live NOT_RUN),
(e) LEFT/shift/number/drop **PASS** contained, double-collect **BLOCKED**
(mineflayer mode6 unimplemented), (f) quit 2→1 **PASS**, zero/disable unproven.
Rerun path: `powershell -File validation/mineflayer/gate-boot.ps1`.

## Versioning / semver notes

- Current version: `0.1.0-SNAPSHOT` (pre-1.0; no stability promise yet).
- The frozen contract is `contracts/api-v1` (ADR-0001, A1–A18). Behavioural
  changes land as ADR amendments in the ADR-0002+ series
  (`ADR-0002-item-templates`, `ADR-0002-panvas-integration`,
  `ADR-0003-components-qol`) with an ack round — in particular any `SlotSpec`
  shape change (e.g. deferred `TOOLTIP_STYLE`/CMD fields) requires an
  amendment first; parallel types are not an accepted path.
- Deprecations inside a major line follow the M4 precedent (unify to one type,
  bridge or zero-length in-tree window recorded in the ADR).
- The vendored Panvas pure layer carries an **open licence confirmation**
  (see `LICENSE`) — do not distribute it externally until resolved.

## Licence

MIT for the original ReactGUI code — see `LICENSE`, including the explicit
open-policy provenance note for the vendored Panvas pure-layer files.

# ADR-0002 — Panvas integration (delimited layer)

- **Status:** Implemented, 2026-12-30. Implements ADR-0001 A13 / contracts/api-v1 §7; does not amend the contract.
- **Inputs:** shared `research/panvas` (source-verified inventory), `contracts/api-v1` §7,
  ADR-0001 A13. Exploration evidence is in `research/panvas` (paths, signatures with
  file:line, maturity, conflicts). This ADR records what was kept, wrapped, and replaced.

## Context

Panvas was **found**, not fabricated: it is the owner's package
`dev.xhue.spyglasschillums.gui.panvas` inside sibling plugin SpyglassChillums
(`W:\Dev\IdeaProjects\SpyglassChillums`), not a standalone project or published artifact.
No other copy exists in `W:\Dev\IdeaProjects` (path glob `**/panvas/**`), and there are no
Panvas mentions in comet-freebuild docs or ClubKenoX. Its six pure files have zero Bukkit
dependencies; its Bukkit adapter (`Panvas`) is coupled to Spyglass's `Menu`, `GuiStyle`,
`LoreWrap`, and `MenuListener` (plugin-singleton scheduler/logger, `AnvilGUI`, feature
holders), which collides with the frozen contract (canonical footer slots, palette tokens,
LEFT-default accepts, entity scheduler, `ItemSpec` rendering). SpyglassChillums is not a
git repo and ships no LICENSE file — internal reuse is the owner's call, recorded here as
an open policy, not assumed licence (contracts §10).

## Decision — delimited layer, implemented

### Kept (vendored verbatim, package rename only)

`Direction`, `Bounds`, `Viewport`, `Canvas`, `SparseCanvas`, `PanvasPlan` plus their four
test classes, moved to `co.cometfreebuild.gui.panvas` under
`src/main/java/co/cometfreebuild/gui/panvas/` and
`src/test/java/co/cometfreebuild/gui/panvas/` (53 tests incl. the 4,000-case seeded sweep).

Verification: every vendored file is **byte-identical to its SpyglassChillums source after
replacing only** `dev.xhue.spyglasschillums.gui.panvas` → `co.cometfreebuild.gui.panvas`
(package lines and `PanvasPlanTest` imports) — checked programmatically for all 10 files.
The only other deviation is inside that equivalence transform: two javadoc `{@link Panvas}`
tokens (in `Canvas.java`, `PanvasPlan.java`) now read `{@link PanvasAdapter}`, because the
Comet adapter carries that name. No logic, signature, or constant changed.

### Wrapped

- **Seam:** `Canvas<T>.at(x,y)` (O(1), null = empty) and
  `PanvasPlan.of(Viewport, Bounds, step 1–9, hasBack) → List<Tile>` (one tile per slot:
  `Cell/Pan/Edge/Fixed{INFO,BACK,HOME,CLOSE,NOTICE}/Filler`) — unchanged, vendored above.
- **New Comet adapter `PanvasAdapter`** (same package, pure JDK, no Bukkit/`ItemSpec`
  dependency): `interpret(Tile, shiftClick, pagePanEnabled) → Decision(outcome, targetViewport)`.
  It carries the original adapter's click table across under contracts §7: left click runs
  cells, steps pan arrows, and runs Back/Home/Close; shift-left pages **only when the screen
  opts in** (default OFF, matching §6 LEFT-default accepts); refusing combinations yield
  `NONE`. Pan targets pass through already-clamped from `Tile.Pan`. Precondition documented
  in the class: only LEFT/SHIFT_LEFT reach it — the §6 binding gate owns all other clicks.

### Replaced (deliberately not vendored)

`Panvas` (Bukkit adapter), `gui/Menu`, `gui/GuiStyle`, `gui/LoreWrap`,
`listeners/gui/MenuListener` — per ADR A13: Spyglass singleton coupling, `displayName`
items (contract §5 mandates `ITEM_NAME` via the single `render(ItemSpec)`), named colours
(contract mandates palette tokens), global Bukkit scheduler (contract §8 mandates the
entity scheduler), and a dock layout the canonical footer must override on paged screens.

**Deferred, not dropped:** converting tiles to rendered items (`Tile → ItemSpec` specs and
`Binding`s for §6 dispatch) belongs with the reconciler/items lanes once their types are
stable — at implementation time `co.cometfreebuild.gui.item.ItemSpec` had just landed
(items lane) while `SlotSpec`/`Binding`/`RenderPlan` did not yet exist in `src` (grep
evidence, 2026-12-30), so `PanvasAdapter` depends only on vendored types and compiles
standalone. The dock row remains a `PanvasPlan` region; canonical-footer-wins on paged
screens is the §2 Layout lane's rule when screens are built.

## Evidence

- Build (BuildQueue, `buildq.exe cmd.exe /c mvn test -Dtest=BoundsTest,ViewportTest,SparseCanvasTest,PanvasPlanTest,PanvasAdapterTest`):
  **BUILD SUCCESS**, Tests run: **58**, Failures: 0 (53 vendored + 5 new `PanvasAdapterTest`), 2026-12-30.
  (An earlier run failed 1 adapter-test expectation — page origin clamps at the content edge;
  fixture widened, now green under surefire and in an isolated javac/JUnit rerun.)
- No-invented-API review: `grep dev.xhue|GuiStyle|ItemStack|new Panvas|MenuListener|LoreWrap`
  over `src/main/java/co/cometfreebuild/gui/panvas` returns no matches; the only new public
  API is Comet-side `PanvasAdapter` above. Original Panvas facts (fixture timing 0.47 ms,
  Paper probe, client-unverified items) remain as recorded in `research/panvas` — not re-claimed here.
- Paper pin: comet pom already pins paper-api 26.3.build.278 (contracts §7); vendored pure
  layer needs no dependency change. 277→278 is verified by the green build above.

## Consequences / open owner policies

- **Licence:** owner internal-reuse confirmation for the SpyglassChillums copy remains open
  (no LICENSE/git there); vendoring is recorded, not licence-assumed. Removing the copy is a
  package delete if the owner declines.
- No launch screen currently needs true 2D panning (Keno board is deliberately 45-fit;
  Comet lists are 1D paging). The layer is dormant-ready: first real consumer triggers the
  `Tile → ItemSpec/Binding` rendering step with the reconciler lane.
- Amendments to the *contract* still require ADR-0003+; this ADR only records the §7 disposition.

## Addendum 2026-12-30 — canonical home is ReactGUI (provenance resolution)

The first implementation (above) landed the vendored copy in comet-freebuild
(`co.cometfreebuild.gui.panvas`) during the swarm. Coordinator provenance check (file
timestamps 2026-12-30 00:45–00:46 local, written by the panvas lane this swarm — this ADR
and shared `implementation/panvas` are the creating record) resolved these copies as
lane-prototyped, not pre-existing owner integration. Per contracts §7 the canonical home
is ReactGUI: all 12 files (7 main incl. `PanvasAdapter`, 5 tests) migrated to
`dev.reactgui.panvas` by package-rename only (byte-identical after rename, verified),
this ADR relocated here, and the comet copies deleted. Comet `src` carries no
`co.cometfreebuild.gui.panvas` references afterward. `ComponentStripPolicyTest` in comet
is unrelated packetguard work (not panvas-lane authored) and was not touched.

## Addendum 2 2026-12-30 — Tile→SlotSpec/Binding adapter completed (s2-panvas-seam)

The deferred step above is now implemented in `dev.reactgui.panvas.PanvasAdapter`:
`Handlers<T>` (cell spec/action functions, pan/back/home handlers, optional info supplier,
filler material, step, `pagePanEnabled`, `pagedFooterWins`) and
`place(RenderPlan.Builder, List<Tile>, Canvas<T>, Handlers<T>)`. Cells flow through the
caller's spec/action functions (null value or null spec → filler, mirroring the original
adapter; null action → spec with no binding). Pan arrows bind NAV accepting LEFT only by
default, LEFT+SHIFT_LEFT when page-panning is opted in, routing the clamped step/page
`Viewport` to `onPan`. Edge/filler are inert. Dock chrome reuses dx `Chrome` specs
(back/close/filler) and palette-tag MiniMessage via `ItemBuilder`; with
`pagedFooterWins` the dock BACK/INFO/HOME/CLOSE tiles place filler with no binding so the
canonical paged footer (§2 Layout) owns those slots. The vendored `Chrome` enum vs
dx `Chrome` class name clash is resolved by fully qualifying dx calls (no vendored-file
change; pure layer still byte-identical to SpyglassChillums modulo package rename).

Verification on the ReactGUI 26.3.build.278 pin: isolated javac/JUnit run over the exact
Maven classpath — 65/65 Panvas tests green (53 vendored incl. 4,000-case sweep, 5 decision,
7 new slot-adapter) plus `PaletteContrastTest` 3/3 (palette parity + contrast + snapshot
lint; adapter introduces no new tokens/hex — primary/muted/text/accent, faint only for the
inert edge label following dx dim-arrow precedent). Whole-module surefire runs were
attempted three times via BuildQueue: zero Panvas errors each time; compile blocked only
by sibling-lane errors in flight (events fixed theirs mid-session; sync
`SessionViewerSource` final-class inheritance remained at last attempt) — module-level
green re-verification rides with integrate. Licence provenance unchanged: owner
internal-reuse confirmation remains an open policy.

# ADR-0002 — Single ClickCtx and Binding (events hardening)

- **Status:** Accepted (implemented), 2026-12-30. Amends ADR-0001 contracts §2/§6 surface details; no §A1–A18 reversal.
- **Peers consulted:** sessions (no objection; pass-through return ownership confirmed — sessions dispose has no sweep), reconciler (accepted; two notes adopted below).

## Problem

Two parallel click stacks had grown: root `dev.reactgui.ClickCtx` interface + `Binding` record
(reconciler/examples/dx, headless `FakeGuiRuntime`) versus `dev.reactgui.event.ClickCtx` class +
`SlotBinding` (live Bukkit listener). Neither wired to the other; a screen could not be both
rendered by the reconciler and dispatched by the listener without an undocumented translation.

## Decision

1. **One `ClickCtx`:** the root interface `dev.reactgui.ClickCtx` is canonical. It gained
   default methods `viewer()` (Player, null headless), `action()` (UNKNOWN headless) and
   `defer(Runnable)` (inline headless). The live implementation is
   `dev.reactgui.event.BukkitClickCtx`; the former event-lane ClickCtx class is deleted.
   `navigate/back` forward to a `NavigationPort` port supplied by the sessions/dx runtime
   (default port throws → contained SEVERE, fail-loud, never silent); `close()` is the
   listener's deferred revalidated close.
2. **One `Binding`:** the root record is canonical, extended with `passThrough` +
   `incomingAcceptor` + `acceptsIncoming()` (fail-closed) and a `passThrough(...)` factory.
   `dev.reactgui.event.SlotBinding` is deleted; `event.GuiScreen.bindings()` now returns
   `Map<Integer, dev.reactgui.Binding>`. Invariant (reconciler note adopted): **handler == null
   iff passThrough**, enforced in the compact constructor. Reconciler equality now includes the
   acceptor — screens must reuse a stable acceptor instance, not a fresh lambda per render
   (identity churn would surface as spurious action-change patches; same semantics as handler refs).
3. **Submit:** the listener's submit-once now delegates to the shared root `SubmitGuard`
   (per-viewer key prefixing + containment feedback in the listener wrapper).
4. **Pass-through return ownership:** `EventContainmentListener` returns pass-through contents
   on close (MONITOR), quit (MONITOR) and plugin disable — claim slot first (`setItem(null)`),
   then give (inventory, dropped leftovers via `World.dropItemNaturally`). Claim-first makes
   the sweep idempotent across close→quit→disable sequences (never double-return). Sessions
   dispose intentionally does not sweep (confirmed with sessions lane).

## Rejected alternatives

- **Keep both, document duality:** rejected — two handler contexts with near-identical names is
  exactly how a handler ends up wired to the wrong runtime; the merge cost was low (no production
  screen implemented the deleted types; `new Binding(` existed only inside Binding's factories).
- **Event types canonical, root deleted:** rejected — the reconciler/example stack (majority of
  call sites) already diffs and renders against root `Binding`/`ClickCtx`; deleting those would
  churn every lane for no semantic gain. Root types were the superset (kind/sound/cooldown,
  navigate/back/close contract shape).
- **Sessions-owned pass-through sweep via dispose hooks:** rejected — sessions has no knowledge
  of pass-through semantics; the listener that un-cancels those slots owns their lifecycle.
  Dispose-hook sweeps would also race the close event ordering.

## Consequences / verification

- `SlotBinding`/event-`ClickCtx` deletions are breaking for any out-of-tree implementor of
  `event.GuiScreen.bindings()` (in-tree: sessions test fake migrated, 1-line type swap).
- Safety matrix re-verified in-tree: shift top/bottom, collect, number-key, offhand −1,
  drop/ctrl-drop, creative clone+resync, all bundle actions, UNKNOWN, bottom-started drags,
  pass-through resolution + close/quit return, burst/cooldown, submit-once/retry-after-throw,
  defer revalidation, NavigationPort delegation, handler containment (stay-open) vs render
  fail-close (TickBatcher `FlushResult.failed` → sessions closes that session only).
- Evidence: shared `impl/events-hardening`; subset javac+JUnit console 68/68
  (event 42 + sessions 16 + reconciler 10).

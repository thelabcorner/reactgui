# Item-duplication research — vectors, 26.3 evidence, ADR clauses, tests

**Status:** Step 1 of the events/session-security pentest (stage-3 task `swt_b_a1b19224`).
**Scope:** ReactGUI (`W:\Dev\IdeaProjects\ReactGUI`) only. ClubKenoX/comet-freebuild are
read-only references. Nothing here was run against production or `:25581`.

## Method and evidence grading

- **VERIFIED-26.3** — confirmed against the local `paper-api-26.3.build.278-stable.jar` /
  `paper-26.3.jar` by `javap`/bytecode inspection in stage-1 lanes (`research/events`,
  `research/reconciler`, `research/sessions`, `research/items`), or by Javadoc semantics
  read from the matched sources jar.
- **VERIFIED-PRIOR** — proven in shipped code/history (ClubKenoX incidents I1–I5,
  `docs/club-keno-port-26.3.md:230-264`; comet Live70 `ContainerClickPolicy`).
- **UNVERIFIED** — named below with the exact missing artifact. No live-client claim in
  this document rests on an UNVERIFIED row.

## Root-cause taxonomy (why GUI dupes happen at all)

1. **Uncancelled vanilla container logic.** If a click event on a virtual top inventory is
   not cancelled, the vanilla container menu moves real stacks: shift-click pours bottom→top,
   collect-to-cursor vacuums similar stacks out of the top, number-key/offhand swaps the icon
   into a real hotbar slot, Q drops it. Cancellation is the *only* barrier — handler logic
   running afterwards cannot un-move a stack.
2. **Drags are a separate event.** `InventoryDragEvent` does not fire click events; a drag
   starting in the bottom inventory still paints top slots (raw slots are global).
3. **Cursor carry.** Whatever sits on the cursor at close/steal time becomes real. Cancelled
   clicks keep icons off the cursor; pass-through deposits are the deliberate exception and
   must be returned transactionally.
4. **Client prediction.** The client predicts creative clone / slot changes locally; the
   server must cancel *and* resync (`updateInventory()` next tick) or the prediction sticks.
5. **Bundle sub-actions.** Six `InventoryAction` bundle verbs move stacks into/out of a
   cursor bundle without any plain pickup/place leaving a trace in naive listeners.
6. **Reference sharing.** `CraftInventory.setItem` copies (`asNMSCopy`, no packet —
   VERIFIED bytecode, reconciler lane), so post-placement mutation is a *loss* bug, while a
   shared factory prototype returned without cloning is a *poisoning* bug (mutate once,
   render corrupted forever). Clone-on-return is the defence.
7. **TOCTOU / stale authority.** A binding map, price, or lore read at render time is stale
   by click time. Authority must be re-read from state at dispatch/apply time, guarded by
   generation tokens; cooldowns are UX, idempotency is the security control.
8. **Registry desync.** A parallel viewer registry cleaned by the wrong screen's close
   event silently unsubscribes the successor (ClubKenoX I4, VERIFIED-PRIOR). One registry,
   derived views, identity-guarded removal.
9. **Reopen churn.** Reopen-per-tick loses the cursor, flickers, and races navigation
   (Crash precedent, VERIFIED-PRIOR). Changed-slot writes only.
10. **Readback-as-authority.** Amount/PDC/name on a rendered stack are display only.
    Dispatch authority is holder identity + slot→binding map (ADR A9/A17 family).

## Vector map

Legend: **Evidence** = strongest grade available. **Test** = named test(s) in-tree after
this pentest (stage-1 tests + stage-3 additions in `DuplicationPentestTest`).

| # | Vector | 26.3 evidence | ADR-0001 clause | Defence in code | Test |
|---|---|---|---|---|---|
| V1 | Shift-click top↔bottom (incl. full top, locked/empty) | Action `MOVE_TO_OTHER_INVENTORY`; ClickType `SHIFT_LEFT/RIGHT` (VERIFIED-26.3 javap). Bottom shift pours into top (VERIFIED-PRIOR premium 01 §2) | Decision 6, A3 | Cancel-first; dispatch only on explicit binding accept; LOCKED bottom always cancelled (`ClickPolicy`) | `ClickPolicyTest.shiftTopDispatchesOnlyOnExplicitAccept`, `bottomLockedCancelsEverything`; listener `numberKeyOffhandDropCollectAndShiftBottomAreAllContained` |
| V2 | Double-click collect top/bottom/mixed | `DOUBLE_CLICK` = `COLLECT_TO_CURSOR`; sequence LEFT,LEFT,DOUBLE_CLICK (VERIFIED-26.3 + premium 01) | Decision 6 | Hard-deny action+click in both inventories; absorb LEFT×2 via cooldown+submit | `doubleClickCollectNeverDispatchesTopOrBottom` (policy); listener contained-set |
| V3 | Number-key hotbar swap (top/bottom/outside) + offhand F | `NUMBER_KEY`/`SWAP_OFFHAND`, `getHotbarButton()` 0–8 / **−1 = offhand** (VERIFIED-26.3; `getItem(-1)` AIOOBE is VERIFIED-PRIOR gui-skill 01 §3) | Decision 6 | Hard-deny top; pass-through-only resolution with −1 guard; FREE bottom may rearrange own inventory only | `numberKeyAndOffhandNeverDispatchOverTop`; listener `passThroughResolvesNumberKeyAndOffhandIncoming` |
| V4 | Drop Q/Ctrl-drop (cursor/top/bottom, during nav deferral) | `DROP`/`CONTROL_DROP`, actions `DROP_*_SLOT/CURSOR` (VERIFIED-26.3) | Decision 6 | Hard-deny; clicks during NAV_SCHEDULED still hit the still-current predecessor's holder gate with generation guard | `dropAndControlDropNeverDispatchOverTop`; listener contained-set |
| V5 | Creative clone / UNKNOWN / bundles / shulker-in-top | `MIDDLE`+`CREATIVE` are `isCreativeAction()`; `CLONE_STACK`; 6 bundle actions; `UNKNOWN` click+action exist for mod/Via synthesis (VERIFIED-26.3 javap) | Decision 6 | Hard-deny clicks+actions incl bundles; creative vector schedules next-tick `updateInventory()` resync; UNKNOWN denied by allow-list construction | `middleCloneAndCreativeNeverDispatch`, `everyBundleActionIsDeniedOverTop`, `unknownClickAndUnknownActionNeverDispatch`; listener `creativeCloneIsCancelledAndResyncsNextTick` |
| V6 | Drags: left/right, even/odd, bottom-started painting top, top-only, split cursor | `DragType{SINGLE,EVEN}`; drag fires no click event; `getRawSlots()` global indexing (VERIFIED-26.3 + premium 01) | Decision 6 | `DragPolicy`: any raw in `[0,topSize)` cancels (pass-through-only exception); LOCKED cancels bottom-only too | `DragPolicyTest` (7 tests); listener `dragTouchingTopCancelsAndBottomOnlyDragFollowsPolicy` |
| V7 | RIGHT/SHIFT_RIGHT/MIDDLE/CREATIVE opt-in widening | Right/shift dispatch is binding-allow-list only (VERIFIED-PRIOR CometMenu LEFT-only lineage) | A3 (premium shift-accepts default rejected) | Default `{LEFT}`; explicit per-binding accepts; hard-deny set applies even then | `rightTopDispatchesOnlyOnExplicitAccept`, `shiftTopDispatchesOnlyOnExplicitAccept` |
| V8 | Outside −999, unbound slots, stale-map TOCTOU | `InventoryView.OUTSIDE=-999`; raw-vs-relative slot collision (VERIFIED-26.3 javap) | Decisions 4/6 | Raw-slot classification; absent binding = silent cancel; generation+retired guard before dispatch; handlers re-read state (submit/intents), never lore | `windowBorderAndOutsideNeverDispatch`, `deadTopSlotWithNoBindingIsSilentCancel`; pentest forged-raw-slot test |
| V9 | InputSlot pass-through: extract / return-on-close / quit / nav-with-input / double-return | Pass-through un-cancel is the *only* un-cancel path (ADR A4 rejected pass-through-as-norm) | Decision 6, A4 | Declared slots only, validated incoming (incl −1 guard); listener-owned claim-first return on MONITOR close + MONITOR quit + PluginDisable; idempotent (claim clears slot) | `passThroughAllowsValidatedCursorAndHotbarIncoming`, listener pass-through tests, pentest close→quit sequence + nav-close (`OPEN_NEW`) return tests |
| V10 | Stale-close/nav races, Hub↔Live toggling, ESC-during-deferral, cancelled-open | F1: open-over-open closes predecessor synchronously mid-`openInventory`; F2: `OPEN_NEW` unreliable historically (VERIFIED-PRIOR sessions lane, Paper #2658/#4912) | Decision 4, A5/A6 | Generation bumped at navigate-call; swap in deferred task; transitioning guard; close disposes iff holder==current && !transitioning; cancelled-open disposes fail-closed | `SessionLifecycleTest` T1–T10 (16 tests) incl. I4 headline; `deferRevalidatesScreenIdentityAndGeneration` |
| V11 | Quit/disconnect mid-click/drag/patch/nav; teleport no-close | F4: teleport fires **no** close on 26.3 (VERIFIED-26.3 javadoc); quit purges unconditionally (VERIFIED-PRIOR R7) | Decision 4 (D4) | Quit purge + retire; deferred tasks revalidate online+holder+generation; location-bound screens dispose on teleport hook, others revalidate at click | `SessionLifecycleTest` quit/teleport pins; pentest quit-return test |
| V12 | Disable/reload: zero sessions, no double-return, no handler on disposed | `PluginDisableEvent` + shutdown ordering (VERIFIED-PRIOR sessions §5/R6) | Decision 4 | Sessions shutdown bumps all generations then closes PLUGIN; listener pass-through return is claim-first idempotent vs close sweeps; token+loadSeq stale drops | `SessionLifecycleTest.disableLeavesZeroSessions`; listener disable path shares the tested return method (unit ctor gap: see UNVERIFIED) |
| V13 | Handler exception vs render exception split | Contained-handler vs fail-close-flush is ADR A17 (VERIFIED-PRIOR decision record) | A17 | Handler/submit/deferred: catch-log-actionbar, screen stays open. Render/flush: `TickBatcher` consumes poison mark → `FlushResult.failed` → sessions closes that session only; baseline uncommitted (read-verified `TickBatcher.java:130-136`) | listener `handlerExceptionIsContainedWithActionbarFeedback`, `submitExecutesOnce...`; reconciler/store hardening suites |
| V14 | Click-spam: 65 ms burst, per-slot cooldowns, submit replay (double-purchase) | Double-click LEFT,LEFT prefix (VERIFIED-26.3); SubmitGuard finally-release (VERIFIED-PRIOR I1) | Decision 6 (I1 contract) | Burst throttle + per-(player,slot) cooldown (120/150/200/400/700 by kind); `ClickCtx.submit` once-per-key via shared `SubmitGuard`, key released in finally (throw ⇒ retryable, never wedged/double) | listener burst/cooldown/submit tests; pentest concurrent-replay test (16 threads, exactly-once) |
| V15 | Factory cache mutation / clone-on-return; amount-as-display | `setItem` copies, sends no packet; delivery is next-tick `broadcastChanges`+`matches` diff (VERIFIED bytecode, reconciler lane); `SlotSpec` amount clamp 1..99 in ctor (read-verified) | Decisions 2/5, A9/A10 | `ItemFactory.render` always returns `cloner.apply(prototype)` (production cloner = `ItemStack.clone()`); specs immutable records; amount never read back as state | `ItemFactoryTest` (cloner-per-render), pentest `ItemFactoryCloneIsolationTest` (gui pkg: distinct copy per render, prototype never handed out); `SlotSpec` clamp pin test |
| V16 | Forged/out-of-range raw slots; holder-only routing; readback-as-authority | Packet-shape bounds are comet antixploit's `ContainerClickPolicy` FAIL@700 (VERIFIED-PRIOR Live70, defence-in-depth **outside** ReactGUI); inside ReactGUI the holder gate is the authority | Decisions 3/6 | `getHolder(false) instanceof GuiScreen` only; raw<0 or ≥top+bottom classifications cancel under LOCKED; no `getCurrentItem`/name/amount dispatch anywhere (grep-proven stage 1) | pentest forged-raw test; stage-1 grep (event slice zero hits) re-run in validation |

## Consumer-surface notes

- **LiveBoard (T3):** per-viewer replicas; a viewer's clicks can only dispatch its own
  bindings; shared cells are renders, not containers — extraction has no vanilla path
  because every top click is cancelled before any move logic.
- **TicketResult (T1):** amount=number premium items are display; even if a client
  predicted a pickup, the cancelled event means the server never moves the stack.
- **ManyToMany/SyncRoom (T4):** intents are data, not item movement; `(actor,idempotencyKey)`
  outcome replay + enumerated rejections + no LWW (read-verified `SyncRoom.submit`).
  Cursor item transfer is **not** implemented in v1 (intent-only buttons) — the classic
  M:N cursor dupe surface does not exist yet and must not be added without a SyncRoom
  transaction design (sync §6.2 open policy).
- **DynamicList:** async pages are generation-guarded; stale page clicks land on a
  retired screen and cancel (V8/V10).

## UNVERIFIED rows (exact missing artifacts)

- **Live client prediction per vector** (does a cancelled 26.3-native click ever leave a
  predicted cursor ghost?): needs a native 26.3 client vehicle. Mineflayer native-26.3
  (derived-777) is BLOCKED — generated `data/pc/26.3` definitions absent in
  minecraft-data 3.120.0 (`mc('26.3')===null`), derivation recipe deleted with prior
  cycles (validation README inventory, verified this task). The runnable columns are
  1.21.11-via-ViaBackwards (primary) and 26.1 stock (secondary) — both *translated*
  wires, supporting evidence only per the server-side-readback rule.
- **MockBukkit on Paper 26.3/Java 25:** unverified (ADR-0001 open policy). Pentest uses
  hand-faked Bukkit views + policy engines instead.
- **Typed pass-through ALLOW on a live server:** offline `ItemStack.of(Material)` needs a
  bootstrapped registry, so the listener-level typed path is policy-pinned; live proof
  belongs to the Mineflayer matrix below.
- **PluginDisable return path:** unit construction needs a bootstrapped server
  (`Bukkit.getOnlinePlayers`); the return *method* shared with close/quit is unit-proven,
  the disable loop itself is code-inspected only.
- **Folia multi-region races:** test environment is Paper (single main thread); entity-thread
  confinement is by contract, not live-proven on Folia regions.

## Prior-art dispositions (tested against, not trusted)

Adopted from premium 01 §§2/8 (default-deny matrix, cancel-first, cooldown taxonomy,
ICON_MARK sweeper concept) and gui-skill 01 §3 (8-vector enumeration, −1 offhand guard,
65 ms throttle, pass-through contract shape); rejected per ADR-0001 A3 (shift-accepts
default), A4 (pass-through-as-norm / HIGHEST re-deny), A1 (OPEN_NEW reliance), A10
(reopen/`updateInventory` routine), A17 (unified fail-close). ClubKenoX I1–I5 map to
V10/V13/V14 and the regression harness in `research/dxqa`.

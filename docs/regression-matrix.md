# Regression-suite completeness — sessions T-matrix + incidents I1–I5

Poc gate record (2026-12-30). Canonical run:
`BuildQueue mvn clean verify` → **BUILD SUCCESS, Tests run: 202, Failures: 0**
(84 main sources). Independent re-verification: coordinator + store (202/202)
and dxqa (202/202). Rows below name the executable test that carries each
scenario; the live twin of every row is `docs/live-validation.md`.

## Sessions T-matrix (SessionLifecycleTest, 11 tests) + supporting suites

| Scenario | Executable evidence |
|---|---|
| Stale predecessor close after successor registers = no-op (F1) | `SessionLifecycleTest.hubToLiveStaleCloseDoesNotDeregisterLiveSession`; dx twin: `DxExamplesTest.hubLiveHubLiveNeverFreezes` |
| ESC during navigation deferral disposes + aborts pending nav (D1) | `escDuringDeferralDisposesAndAbortsPendingNavigation` |
| Double navigate supersedes; generation guards minting | `doubleNavigateSupersedesAndGuardsMinting` |
| Quit purges session (zero left) | `quitLeavesZeroSessions` |
| Cancelled open (`view == null`) disposes fail-closed (D2) | `cancelledOpenDisposesFailClosed` |
| Plugin disable closes all, zero sessions left | `disableLeavesZeroSessions` |
| Token-checked deferred close never closes replacement (R2) | `staleCloseNowTokenNeverClosesReplacement` |
| Stale async completions dropped by (token, loadSeq) (R4/D3) | `loadSeqDropsStaleCompletions`; dx twin: generation guard in `dynamicListPagingFooterAndStates` |
| Back-stack factories preserved, cleared on terminal close | `backFactoryPreservedThenClearedOnTerminalClose` |
| Click in-flight gen clears on flush, invalidated by navigate | `inFlightClearsAndIsInvalidatedByNavigate` |
| Session removal hook fires exactly once | `removalHookFiresOncePerRemoval` |
| Burst coalescing ≤1 flush/session; level-triggered equality gate | `TickBatcherTest` (10), `ObservableStoreTest` (14) |
| Flush never reopens; changed-slots-only apply; bailout metrics | `ReconcilerTest` (9), `NoReopenInvariantTest` (2) |

## Incident harness I1–I5 (ClubKenoX production incidents)

| Incident | Rule | Executable evidence |
|---|---|---|
| **I1** Provider threw after debit; double-submit wedged/duplicated | `submit(key, fn)` once-per-key, key released in `finally`; handler exceptions contained, screen stays open (ADR A17) | `DxExamplesTest.submitGuardAbsorbsDoubleClickAndRetriesAfterThrow`, `handlerExceptionContainedScreenStaysOpen`; `EventContainmentListenerTest` (14) incl. `submitExecutesOncePerKeyAndReleasesKeyAfterThrow` |
| **I2** Memory-only `pausedAt` → +57-year resume shift | Time values derived at render from absolute timestamps; never accumulators | `DxExamplesTest.countdownDerivedFromAbsoluteDeadlineNotAccumulator` (restart-simulated) |
| **I3** Stale items; fixed by 1 s global poll | Commit-driven dirty-marking + coalesced entity-thread flush; static screens render zero times | `DxExamplesTest.hubLiveHubLiveNeverFreezes` (flush-without-reopen), `dynamicListPagingFooterAndStates`; `TickBatcherTest`, `NoReopenInvariantTest` |
| **I4** Parallel `liveViewers` set + unconditional close-remove froze Hub→Live board | Single session registry; viewers derived; stale close = no-op; transitioning flag | **Flagship:** `DxExamplesTest.hubLiveHubLiveNeverFreezes` (Hub→Live→Hub→Live, balls 1+2 land), `liveBoardPerViewerSpotsDivergeWithoutLeak`; `SessionLifecycleTest.hubToLiveStaleCloseDoesNotDeregisterLiveSession` |
| **I5** Inconsistent board item language across screens | Canonical `item.BoardCells` templates; amount == number; one glint meaning (CAUGHT/SELECTED); phase-correct lore (WAITING live-only, MISSED final-only) | `BoardCellsTest` (7, golden derivation table), `TemplateTest` (7), `DxExamplesTest.ticketResultGoldenTable` (tiles, payout 20 coins, per-cell material/amount/glint) |

## Supporting suites (full count reconciliation = 202)

| Suite | Tests | Covers |
|---|---:|---|
| `DxExamplesTest` | 9 | headline I4, T3 projection, I2 countdown, I5 ticket, dynamic list, M:N marker (SyncRoom intent deny/fan-out/presence), I1 submit, containment, A9 amount equality |
| `PaletteContrastTest` | 3 | palette code↔yml parity, WCAG ratios (in-Java mirror of contrast.py), rendered-snapshot core lint (no legacy codes/`!`/ALL-CAPS, lore ≤ 8) |
| `event.ClickPolicyTest` / `DragPolicyTest` | 18 + 7 | anti-dupe matrix (shift, number/offhand −1, drop, double-collect, creative, bundle, bottom-started drags), LOWEST cancel-first, raw-slot routing |
| `event.EventContainmentListenerTest` | 14 | default-deny listener, handler-contain vs render-fail-close split, submit-once |
| `gui.ItemFactoryContractTest` | 3 | §5: ICON_MARK byte-1 on every build; default-10 hide-extras fully mapped to `DataComponentTypes` |
| `gui.ItemFactoryTest` / `ItemLintTest` / `item.TemplateTest` | 2 + 3 + 7 | factory cache/clone-on-return; lore rules (≤8 lines, CTA-last interactive-only); template derivation |
| `item.BoardCellsTest` | 7 | I5 golden table, tiles, phase derivation, amount-as-number |
| `store.ObservableStoreTest` | 14 | snapshot/revision, burst coalescing, A→B→A zero-render, equality gate, generation drop |
| `sync.binding.*` (Broadcast/DynamicList/Interest/StoreModelSource/SyncRoom) | 6+6+3+2+8 | T2 identical, T3 derived broadcast, T5 interest, T4 SyncRoom OCC/lease/append/presence + `ApplyResult` rejections |
| `panvas.*` (Bounds/Viewport/Canvas/Plan/Adapter) | 58 | vendored pure layer (53) + adapter (5) |
| `gui.SessionLifecycleTest` / `TickBatcherTest` / `ReconcilerTest` / `NoReopenInvariantTest` | 11+10+9+2 | T-matrix above, batching, diff-apply, no-reopen invariant |

Total: 9+3+18+7+14+3+2+3+7+7+14+25+58+32 = **202** ✓ (sync.binding 25 = 6+6+3+2+8; gui reconciler group 32 = 11+10+9+2; panvas 58).

## Premium checklist evidence (ref12 gate)

- **Contrast:** `contrast.py --palette src/main/resources/reactgui/palette.yml`
  exit 0 at poc gate (text/muted/primary/accent/success/warning/danger/grad_b
  ≥ 7.4:1 AAA on `#100010`; ink 8.15:1 on `#C6C6C6`; `faint` 3.92 decor-exempt
  by name). In-Java mirror + parity: `PaletteContrastTest`.
- **Lint:** rendered-snapshot core rules in `PaletteContrastTest`; full lore/
  template rules in `ItemLintTest` + `TemplateTest`. Upstream Python linter
  (`lint_gui_config.py`) applies to YAML menu/lang files; snapshot-lint over
  rendered plans is the code-driven equivalent (no waiver).
- **Safety boxes** (ref12): default-deny/top-holder/UUID sessions/deferred nav/
  idempotent submit/pass-through return — evidenced by the suites above.
- **Rubric ≥ 85 (ref06 §8):** manual release review gate — not automatable;
  recorded here as an open human gate, not claimed as passed by tests.
- **Release blockers wired as failures:** any lint ERROR-class assertion,
  contrast < 4.5, non-idempotent submit, stale-close regression (I4) — each
  fails `mvn verify` directly.

## Residual gaps (honest)

- Live-client rendering/Folia multi-region rooms: described in
  `docs/live-validation.md`, not yet executed (MockBukkit on 26.3 unverified;
  test-server path instead).
- `TOOLTIP_STYLE` paths deferred (unverified on 26.3); Panvas licence
  confirmation open (`LICENSE` note + ADR-0002-panvas-integration).

## Final addendum — stage-2 growth to 270 (2026-12-30)

- **Final canonical run:** `BuildQueue mvn -B clean verify` (ReactGUI) →
  **BUILD SUCCESS, Tests run: 270, Failures: 0, Errors: 0, Skipped: 0**
  (finished 01:29:21 local, 2026-12-30; forked javac per pom fix). Source
  record: shared `impl/dxqa-integrate` FINAL.
- **poc-202 preserved:** the poc gate reconciliation above (202) remains the
  baseline record; stage-2 growth is additive only — no poc assertions were
  removed or weakened (202 poc → 257 interim → 270 final).
- **+68 delta breakdown (202 → 270):** interim stage-2 baseline 257 (+55
  across stage-2 lanes), then `SubmitGuardTest` +7, `SyncRoomTest` +5
  (8→13, M7 fake-clock TTL/cap/leave suite), `StoreHardening` +1 = **+68**.
  Final run includes `DxExamplesTest` 9/9, `SubmitGuardTest` 7/7,
  `EventContainmentListenerTest` 17/17 (I1 repin), `SessionLifecycleTest`
  18/18, `RealContractBindingTest` 6/6 (t5 resync-count fix),
  `ItemFactoryContractTest` 3/3; all sync/store/item/panvas suites green.
- **Post-ship follow-up D1 (non-blocking, example/dxqa-owned):**
  `example/MarkerDemo.java` injects `System::currentTimeMillis` where
  ADR-0003 requires a monotonic clock for SyncRoom outcomes — migrate the
  example to a nanoTime-derived supplier; no SyncRoom change. (Sync
  semantic review concurred: shared `impl/m7-syncroom-review`.)
- **Mineflayer live gate:** execution + matrix owned by events; record
  pointer: shared `impl/mineflayer-gate-final`. Disposable test servers
  only; never production.

**Correction (2026-12-30):** final gate count is **271/271** (270 above +1
`expiredReexecutionIsObservableViaCounter` test, shared `impl/m7-submitguard`); D1 is
**resolved-in-tree** — `MarkerDemo` now injects a nanoTime-derived monotonic supplier.

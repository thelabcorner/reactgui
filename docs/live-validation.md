# Live validation path (describe-only — poc gate)

Status: **described, not executed** as part of landing this doc. No server was
contacted while writing it. Automated evidence for everything below already
exists headless (see `docs/regression-matrix.md`); live validation closes the
remaining gap — real client rendering, real scheduler timing, real multi-client
propagation — on a disposable test server only.

## Hard rules

- **Never production worlds.** Test servers only, bound to loopback.
- **Never `:25581`.** That port runs the owner's ClubKenoX/Comet deployment
  fixture on this machine and is explicitly out of bounds for ReactGUI
  validation. The sanctioned local test environment is
  `test-server-26.3` on `127.0.0.1:25577` (Paper 26.3, Java 25), or a fresh
  disposable copy of it under a scratch directory.
- Builds go through the machine BuildQueue; never queue a persistent server.

## Path

1. **Build** (queued): `mvn clean verify` in the ReactGUI repo; take
   `target/reactgui-*.jar` from the green run (202 tests at poc gate).
2. **Wire** the examples into a throwaway test plugin (or the comet test
   harness plugin) on a *copy* of `test-server-26.3` — commands that open
   `HubScreen`/`LiveBoardScreen`/`TicketResultScreen`/`MarkerDemo`/
   `DynamicListScreen` against fake model publishers (draw ticker, marker
   intents, paged loader). ReactGUI is a library; there is no standalone
   server entry point to deploy by itself.
3. **Boot** the disposable copy; confirm no ReactGUI errors in `latest.log`.
4. **Smoke scenarios** (map 1:1 to automated tests; each row is the live twin):
   - Hub → Live → Hub → Live while balls reveal; board never freezes (I4) —
     repeat with a second client watching the same draw (T3 fan-out, own-spots
     divergence, no cross-client leakage).
   - Countdown ticks down from the absolute close time; pause/resume across a
     server restart shows the derived remainder, never a shifted deadline (I2).
   - ESC mid-navigation (during the 1-tick deferral) — no resurrection (D1).
   - Rapid-click Buy/confirm 20× — exactly one execution (I1 submit guard).
   - Anti-dupe spot checks: shift-click, number keys, offhand swap, double-click
     collect, drag across top+bottom, drop — nothing moves, nothing sounds on
     dead slots, locked buttons explain via actionbar.
   - Dynamic list: skeleton → content; filter mid-load drops the stale page;
     last-page shrink clamps.
   - Quit with GUI open, plugin disable with GUI open — zero leaked sessions,
     screens closed, no errors on reopen. (Config reload only; never `/reload`.)
   - PAPI absent: screens still open with fallbacks, no raw `%placeholder%`.
5. **Evidence**: server log excerpt (open/close/flush errors = none), screenshots
   of live + result boards from both clients, and a 200× open/close heap sanity
   (instance counts return to baseline).
6. **Teardown**: graceful stop, remove the test jar from the disposable copy,
   restore it to its pre-validation state. Record results against
   `docs/regression-matrix.md` rows (live twin column).

## Fail-closed checks to include every run

- Economy/provider-absent style dependency missing → feature denies with a
  calm actionbar reason, never a half-applied action.
- Render exception in one viewer's screen → only that session closes
  fail-closed; other viewers keep updating (ADR A17 split).

# Mineflayer live gate matrix — final record (stage-3 gate task)

**Vehicle:** mineflayer 4.39.1 (`validation/mineflayer/node_modules`), bots
`RgGate50987` (b), `RgGateLateA/RgGateLateB` (c), `RgGateQuitA/RgGateQuitB` (f),
fresh `RgGate*` per other scenario, script `bots/gate-probe.js`, column
**1.21.11 protocol 774 via ViaBackwards 5.12.0** on a disposable Paper 26.3.278 copy,
port **25772** (probed free from 25772 upward), work dir
`validation/mineflayer/work/gate-server` (removed after run). Verdicts cite SERVER
console evidence in `gate-console-evidence.log` (48 lines; lines 25–48 duplicate
lines 1–24 from `logs/latest.log`). Native 26.3 (777) / 26.2 (776): **BLOCKED** —
`mc('26.3')===null` in minecraft-data 3.120.0 (re-verified pre-boot), derived-777
artifacts absent. Client-side bot dumps were supporting only (most `(no dump observed)`
bot-side; server RGXDUMP lines are the verdicts).

| Cell | Verdict | Server-side evidence |
|---|---|---|
| (a) Same-tick burst patching, no reopen | **PASS** | L1 baseline dump `opens=1`; L2 `RGXBURST applied=50 tick=185 opensDelta=0 baseTick=184`; L3 after-dump `top0=PAPERx50[RGXBURST50] opens=1`. 50 slot writes in one scheduler task, zero extra opens. (Framework TickBatcher coalescing itself is unit-proven; this leg proves burst writes through the listener-guarded screen without reopen.) |
| (b) Hub→Live→Hub→Live (I4) | **BLOCKED** (sub-legs: hub PASS, nav-dispatch PASS, sustained-live FAIL) | Hub leg PASS: L4 hub dump (opens=2), L5 `RGXNAV navigate … screen=live`, opens 2→3 proves the live `InventoryOpenEvent` fired server-side. Sustained-live legs FAIL: L6–L8 dumps `not-open sessions=0` (bot's next clicks already saw `window=none`). Reconciliation: `sessions=` is the *validation plugin's* `openByPlayer` map, not the framework `SessionManager` registry — the plugin's unconditional remove-by-UUID on the hub close (fired synchronously during open-over-open, F1) deregistered the just-opened live entry: the I4 bug class reproduced in plugin code (framework guards identity; unit-proven SessionLifecycle T1). Why the client window itself closed between open and dump is UNVERIFIED (no server close line in evidence; Via/plugin interaction). Back/toggle legs NOT proven live. Full loop not server-proven ⇒ BLOCKED under the ternary scheme (coordinator ruling accepted on supersede). |
| (c) Late joiner snapshot | **PASS** (cell scope; A-continuity observation noted) | L9–L11 A navigates live, `RGXADVANCE rev=1`, `rev=2`. L13–L14 B (joined after advances) dump `top0=PAPERx2[RGXLIVE2] rev=2` — B received the **current** snapshot ✓ (the cell as defined). Observations outside cell scope: L12 A dump stale `RGXLIVE0` amount=1 `sessions=0` (advance re-render missed A after the same plugin map bug); L15 A after B join: `not-open` (A continuity not proven). |
| (d) Ticket four states, amount=number | **PASS** | L16 single dump: `top0=DIAMONDx7[RGXCAUGHT7] top1=EMERALDx12[RGXDRAWN12] top2=RED_DYEx23[RGXYOURS23] top3=RED_DYEx20[RGXMISSED20]` — every amount equals its cell number. |
| (e) Click-deny vectors | **PARTIAL** | Bot-attempted with server dumps unchanged: E1 shift-top (mode 1, slot 0) L17 PASS; E3 number-key (mode 2, slot 0) L19 PASS; E4 drop (mode 4, slot 0 — correct protocol mode this run, no client refusal) L20 PASS. NOT_RUN: E2 shift-bottom and E5 collect — bot `findDiamond()` returned slot −1 (diamond not yet in window scan; give/open race in that bot sequence) → `invalid operation` client-side, no packet sent. Policy/unit-pinned only (not live-attempted): offhand-F, drags, true double-click collect trigger, middle/creative. |
| (f) Quit/disable zero sessions | **PARTIAL — zero claim BLOCKED** | Quit leg PASS: L22 `RGXSESSIONS count=2` (both open) → L23 `count=1` after A quit. Close-to-zero leg FAIL: L24 still `count=1` after B `closeWindow()` — the remaining entry is **B's stale plugin-map entry**: B's client window was already gone (same window-loss as (b)), so no server `InventoryCloseEvent` fired to remove it; B's actual quit happened in bot teardown *after* the query. Disable leg NOT_RUN: no `RGXDISABLE` lines in evidence — RCON auth failed in gate-boot (force-terminate fallback), and evidence extraction ran before stop, so any onDisable log was never captured. Zero-sessions is **not** server-proven; do not claim it from this run. (Framework SessionManager quit/dispose-to-zero is unit-proven in SessionLifecycleTest.) |

## Teardown proof

- Gate server PID **49008** (boot `BOOT_STARTED pid=49008 port=25772`): run output
  `PID_GONE pid=49008 gone=True`; re-checked this filing: `49008 absent (gone)`.
- Port **25772**: free at final check (`Get-NetTCPConnection` — no listener).
  Never contacted `:25581` (68480's server) at any point.
- Work dir `validation/mineflayer/work/gate-server`: removed (`exists=False`),
  also verified absent for `dupe-server`. Evidence preserved under `results/`.
- Final java processes (with command lines, this filing check): **49580**
  `paper-1.16.5-794.jar` (pre-existing), **58892** Gradle daemon 9.8.0,
  **68480** `paper.jar` (the :25581 server — pre-existing, untouched),
  **8104** `paper.jar` log4j-debug (pre-existing). Identical set to the pre-boot
  list; none gate-attributable. Coordinator-observed transients
  (5600/27160/29584/56728/58500/72716/19620/29284/75392) are absent now and align
  with BuildQueue mvn/javac forked JVMs during the window, not gate spawns
  (gate spawn list this run: only 49008; prior dupe task spawns 53524/74416 also gone).
  **13432**: absent at final check; not in pre-boot list and not a gate spawn —
  classified non-gate transient by exclusion (its command line was not captured
  at the coordinator's check, so attribution is stated as by-exclusion, not proven).
- Teardown path caveat: RCON auth failed in gate-boot (both dupe and gate runs)
  → force-terminate fallback; port-free/work-removed still verified above.

## Rerun path

`powershell -NoProfile -ExecutionPolicy Bypass -File validation\mineflayer\gate-boot.ps1`
(probes free port from 25772, boots disposable copy, runs `bots/gate-probe.js`,
extracts server evidence to `results/gate-console-evidence.log`, tears down).
Known plugin-level fixes already landed locally after this run (identity-guarded
plugin `onClose`, bot give-before-open) were **not** re-booted per coordinator
filing guidance — a rerun with the fixed plugin is the path to upgrade (b)/(c)/(f).

## Coordinator re-run addendum (2026-12-30)

Events re-booted the disposable gate server (127.0.0.1:25772, PID 75136) during its
execution turn after filing v2 above. Second-boot server log preserved as
`results/gate-rerun-console.log`: burst re-confirmed (`RGXBURST applied=50 tick=199
opensDelta=0`), late-joiner legs re-confirmed (`RGXADVANCE rev=1,2`, LateB nav),
ticket dump identical amounts 7/12/23/20, E-sequence dumps unchanged — but **no
Hub->Live toggle legs and no RGXSESSIONS lines** were reached before teardown, so
cell verdicts above are unchanged (b/f remain BLOCKED; e remains PARTIAL).
Coordinator teardown of the orphaned re-run: stopped probe node PID 73132 and gate
server PID 75136 only, removed `work/gate-server`, verified port 25772 free and
final java PIDs exactly the pre-existing {8104, 49580, 58892, 68480}; `:25581`
never contacted. Shared canonical record merged to `impl/mineflayer-gate-final` (v2).

## Dxqa independent corroboration addendum (2026-12-30)

A second independent execution by dxqa (bound task, shared `impl/mineflayer-gate`;
waited for events pid-gone + dir-absent before booting its own disposable copy on
127.0.0.1:25772; its evidence overwrote `gate-console-evidence.log` by gate-boot
design — 40 RGX lines, dxqa run 01:36:44–01:38:30) converges with the verdicts
above: (a) PASS (`RGXBURST applied=50 tick=199 opensDelta=0`); (c) PASS (LateB
rev=2 snapshot, A unchanged after B join in this run); (d) PASS probe board
amounts 7/12/23/20 (full 45-cell live NOT_RUN); (e) shift-top, shift-bottom,
number-key, drop PASS-contained with server dumps unchanged — combined with
events run evidence, **E2 upgrades to PASS-contained** (dxqa bot sequence reached
the diamond and the server dump held); double-collect remains BLOCKED
(mineflayer mode6 unimplemented client-side, raw-write follow-up).
(f) dxqa quit leg NOT_RUN (node died after E5, F bots never spawned) — zero
remains BLOCKED across both runs (events quit decrement 2→1 is the only quit
evidence; disable leg BLOCKED in both: RCON stop failed, force-kill fallback).
(b) remains BLOCKED as scripted (bot window null at B clicks, no RGXNAV for B in
dxqa run); I4 mechanism PASS-evidenced via (c) in both runs (RGXNAV + in-place
RGXLIVE2 renders). Native 26.3 BLOCKED in both (`mc('26.3')===null`).
Teardown (dxqa-run): own gate PID force-terminated after RCON failure, port 25772
free verified twice, work removed; coordinator final recheck: work absent, port
free, java = pre-existing {8104, 49580, 58892, 68480} + one post-teardown
transient (39428, non-gate by port/work evidence); `:25581` untouched.

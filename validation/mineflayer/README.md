# Mineflayer validation vehicle (scaffold)

Disposable-server live-validation harness for ReactGUI poc-qa-docs. **Describe/inventory
scope:** this directory proves the vehicle exists and boots; it makes **no PASS claims**
(verdicts need server-side readback evidence — see `docs/regression-matrix.md` and
`docs/live-validation.md`).

## Vehicle inventory (2026-12-30, exact)

| Artifact | Reality |
|---|---|
| Node / npm | v24.21.0 / 11.19.0 (ToolchainBin) |
| Java | Temurin 25.0.5.1+2 (`W:\Toolchains\Java\current\bin\java.exe`) |
| `minecraft-data` | **3.120.0** at `comet-freebuild/node_modules/minecraft-data` — generated dirs present: 1.21.1, 1.21.3–1.21.9, 1.21.11, **26.1**; **26.2/26.3 dirs absent** (`mc('26.2')===null`, `mc('26.3')===null` verified by node probe) |
| `protocolVersions.json` (3.120.0) | lists 26.3=777 (dataVersion 5023), 26.2=776 (4903), 26.1=775 (4786), 1.21.11=774 (4671) — metadata only, no generated definitions for 776/777 |
| `mineflayer` package | **absent** at comet-freebuild root (pinned here as 4.39.1 in `package.json`; install step below) |
| Test server source | `comet-freebuild/test-server-26.3`: `paper.jar` 55,330,203 B, ViaVersion/ViaBackwards **5.12.0** in plugins, `cache/mojang_26.3.jar` 62,294,556 B (derived-777 derivation source), properties: port 25579, online-mode=true, white-list=true, rcon 25575 |
| Precedent | implementation-status Live13–Live15/Live46/Live50: derived-777 native recipe (config/play packet-id remaps from pinned server jar, PROFILE component id 72, login `sessionId`, 777 teleport fields + mineflayer loader/physics probe patches; definitions deleted with each cycle); 1.21.11-via-ViaBackwards full column; 26.1 stock column (Live50); server-side-readback rule (client readback supporting only) |

## Column choice

- **Primary: 1.21.11 (protocol 774) via ViaBackwards** on the disposable 26.3 copy —
  generated definitions resolve in minecraft-data 3.120.0; strongest precedent
  (full column PASS under 5.12.0 baseline and 5.13.2 signal in Live40–Live51).
- **Secondary: 26.1 stock (775) via ViaVersion** — definitions resolve; Live50 precedent.
- **BLOCKED: native 26.3 derived-777** — exact missing artifacts: generated
  `data/pc/26.3` definitions (absent, `mc('26.3')===null`), mineflayer package
  (absent locally until install below), and the Live14 multi-step derivation
  (packet-id remaps + probe patches; definitions deleted after prior cycles).
  Derivation source `mojang_26.3.jar` is present if a future task re-derives.
  Synthesized 26.2 (776) is likewise BLOCKED (no `26.2` dir; Live48/Live49 recipe in status doc).

## Usage

```powershell
# 1) install the vehicle (finite install — run through the BuildGovernor queue per machine rule)
& 'C:\Program Files\BuildGovernor\buildq.exe' cmd.exe /d /s /c "npm install --prefix validation\mineflayer --no-audit --no-fund"

# 2) build the example plugin jar (javac against paper-api from the local Maven cache; see shared research/mineflayer-vehicle for the recorded command)

# 3) disposable boot dry-run: copies the test server to validation/mineflayer/work/server,
#    fresh loopback port (default probe from 25671, NEVER :25581), offline mode,
#    installs the example jar, boots, runs bots/join-confirm.js, RCON-stops,
#    verifies the port is free, deletes the scratch copy.
powershell -File validation\mineflayer\boot-disposable.ps1
powershell -File validation\mineflayer\boot-disposable.ps1 -BotVersion 26.1 -KeepWork
```

`bots/join-confirm.js` runs sequentially: bot A joins → spawn → `/rgx-ping` →
chat round-trip observed → quit; then bot B. It prints `OBSERVED` lines only.

## Dry-run record (2026-12-30, scaffold task — observations only, no PASS claim)

`boot-disposable.ps1` run: disposable copy of `test-server-26.3` on loopback
**port 25671** (never :25581), example jar installed, `BOOT_OBSERVED Done`
(pid recorded in run output), then sequential bots (column 1.21.11 via
ViaBackwards 5.12.0): `RgXBotA` spawn + `/rgx-ping` → `reactgui-validation pong`
chat observed; `RgXBotB` same; `BOT_RESULT exit=0`. Teardown: RCON `stop` sent,
`PORT_FREE port=25671 free=true` (independently re-probed bindable after exit),
scratch work dir removed, source server untouched. Client-side chat readback is
supporting evidence only per the server-side-readback rule — this dry-run
proves boot/join/round-trip/teardown plumbing, not any GUI verdict.

## Rules

- Disposable loopback copies only; **never :25581, never production worlds**.
- Teardown always runs (RCON stop → port-free check → scratch removal);
  the source `test-server-26.3` is read-only input and is never modified.
- No PASS claims from this harness alone: client-side readback is supporting
  evidence only; verdicts require server-side readback (`docs/live-validation.md`).

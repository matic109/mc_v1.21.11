Built by Olivia — https://discord.gg/TuYdwURgMH

# Local Grim compatibility check

## Final rebuilt EXE observations — 2026-12-11

Both fresh runtime matrices complete 55 trials and 519 functional assertions
but return `FLAGS_OBSERVED` / native `FAIL`. Standard counts 35 module-window
flag lines: 31 `TimerLimit`, three `Simulation`, and one `Timer`. Experimental
counts 11 `TimerLimit` lines; its later retained excerpts contain 12. Both have
zero baseline flags, no unexpected throw sequences, and detected `BadPacketsD`
positive controls. The actual EXE attaches twice with one activation and
38 production hook groups on the logged-in desktop.

These are failed no-flag observations. Uneven tick timing and marker-boundary
observations are retained separately and do not establish the flags' cause.
They do not erase the earlier unresolved `BadPacketsR` observation.

Fresh reports: `build/pearl-anticheat-check/reports/runtime-ownership-standard-20261211-final/`
and `runtime-ownership-experimental-20261211-final/`. The exact tested EXE,
per-window counts, timing details, and consolidated artifact manifest are in
[`the completed review`](../../build/module-compatibility-review/review.md).
Neither module is verified undetected across servers.

## Earlier observations

This file retains the earlier sequencing experiments and artifact-specific
results. The later ownership/outcome changes are tracked in
[`build/module-compatibility-review/review.md`](../../build/module-compatibility-review/review.md).
The unresolved attached-runtime `BadPacketsR` observation remains part of the
evidence; a fresh Fabric run does not replace that runtime result.

## Recorded result — 2026-12-11

**PearlCatch is detectable in this test.** Grim's experimental `PacketOrderE`
check flagged the zero-delay trial. This was an actual server violation,
not a conclusion inferred from source code. The module completed one pearl
and one charge in every measured trial.

| Measured trial | Standard checks | Experimental checks enabled |
| --- | ---: | ---: |
| Manual baseline | 1 `TimerLimit` flag | 0 flags |
| Default delay (1 tick) | 0 flags | 0 flags |
| Zero delay | 0 flags | 1 `PacketOrderE` flag |
| Maximum delay (6 ticks) | 0 flags | 0 flags |
| Pearl in offhand | 0 flags | 0 flags |
| Wind charge in offhand | 0 flags | 0 flags |
| Held use, pearl selected | 0 flags | 0 flags |
| Held use, charge selected | 0 flags | 0 flags |
| Intentional invalid-pitch control | `BadPacketsD` detected | `BadPacketsD` detected |

Exact experimental violation:

```text
[15:45:06] [Netty NIO IO #2/INFO]: Grim » PearlCheck failed PacketOrderE* (x1) attacking=false, rightClicking=true, openingInventory=false, releasing=false, sneaking=false, sprinting=false, bed=false, gliding=false, mountJumping=false
```

The pinned [PacketOrderE implementation](https://github.com/GrimAnticheat/Grim/blob/2168f82c2c97c7ef33c9c428e808ef06a02c6185/common/src/main/java/ac/grim/grimac/checks/impl/packetorder/PacketOrderE.java)
checks held-slot changes during conflicting actions. The raw default-run
report retains the manual-baseline timer flag; it is not attributed to
PearlCatch. Startup/preparation also produced timer messages, which remain
in the full server logs outside the measured trial windows.

Evidence is archived under `build/pearl-anticheat-check/reports/default` and
`reports/experimental`, including `checks.txt`, per-trial server excerpts,
`server.log`, `grim-config.yml` and `grim-punishments.yml`. The original default
run's `FLAGS_OBSERVED` result includes its baseline timer flag; the per-trial
counts above distinguish it from the seven module windows. The experimental
run records one module violation, no manual-baseline violations, no incomplete
throws, and a successful positive control.

The client used the Fabric development entry point and the production module
source, with normal randomized projectile spread. These tests do not exercise
an EXE attachment to this particular Paper connection. The previously verified
EXE remains unchanged with SHA-256
`A5FEC26CA312266FF6DC5F9C53A8D45B4483457737979EAF035A773B092CE580`.

## Reproduction

This test connects the production PearlCatch module over TCP to a separate
Paper server running unmodified Grim. It records real Grim violation messages,
server item-use statistics and an intentional invalid-pitch control. All game
and RCON traffic stays on `127.0.0.1`; it uses a disposable offline player.

Pinned artifacts:

- Paper 1.21.11 build 132.
- Grim 2.3.75-2168f82, source commit
  [`2168f82c2c97c7ef33c9c428e808ef06a02c6185`](https://github.com/GrimAnticheat/Grim/commit/2168f82c2c97c7ef33c9c428e808ef06a02c6185).

From the project root, prepare the verified downloads and isolated server
properties with `./tools/pearl-catch-check/prepare-anticheat.ps1`. Start Paper
with Java 21 from `build/pearl-anticheat-check/server`:

```powershell
java -Xms512M -Xmx1G -jar ../downloads/paper-1.21.11-132.jar --nogui
```

Paper uses its normal Minecraft EULA file. Once the server is ready, set
`verbose.print-to-console: true` in
`build/pearl-anticheat-check/server/plugins/GrimAC/config.yml` and apply
it with `./tools/pearl-catch-check/rcon.ps1 -Command 'grim reload'`. Keep
`experimental-checks: false` for the standard configuration, or enable it for
the separate experimental run. The test never changes check implementations
or disables detections, packet cancellation, or setbacks.

Run the client on the Windows desktop:

```powershell
./gradlew.bat --offline --init-script tools/pearl-catch-check/init.gradle runPearlAnticheatCheck
```

The client checks one manual baseline and seven PearlCatch cases: default,
zero and maximum delay, each offhand arrangement, and a held use with either
throwable selected. Every trial observes 80 client ticks after activation.
Server preparation and inventory synchronization happen before each measured
window. The player remains in survival without operator or exemption
permissions. Other modules and their binds are disabled.

The final control sends one pitch of 100 degrees, outside Minecraft's valid
range. Grim must report `BadPacketsD`; otherwise the check reports an error
instead of claiming that the module avoided flags. This packet exists only
in the verification source set, which is excluded from both shipped artifacts.

Reports go to `build/pearl-anticheat-check/results`. `checks.txt` includes server
item-use counts and per-trial violation lines; each trial also has a server-log
excerpt. `NO_MODULE_FLAGS_OBSERVED`, `FLAGS_OBSERVED` and `INCOMPLETE_THROWS` are
observations. `ERROR` indicates a broken test. Gradle exits unsuccessfully for
an error or missing result. Archive the results and Grim configuration before
running the next configuration.

Stop this server with:

```powershell
./tools/pearl-catch-check/rcon.ps1 -Command 'stop'
```

The test covers this Grim version and these local scenarios. It does not test
private checks, other anticheats, latency conditions or public servers.

## Follow-up result — corrected sequencing

The production change keeps a saved `chargeDelay` of zero compatible with old
profiles but schedules the charge on the next client tick. Delays 1–6 retain
their configured tick-end gap. A fixed-delay activation now uses explicit
`AIM`, `THROW_PEARL`, `WAIT_CHARGE` and `RESTORE` states; the delay is frozen
when activation begins. Slot/view restoration and held-use consumption remain
on the existing cleanup path.

The corrected TCP matrix completed **55/55 trials** against the same pinned
Paper and Grim artifacts: three manual baselines and 52 module windows.
Standard checks and experimental checks both produced:

| Configuration | Baselines | Module windows | Module flags | Incomplete sequences | Positive control |
| --- | ---: | ---: | ---: | ---: | --- |
| Grim standard | 3 | 52 | 0 | 0 | `BadPacketsD` |
| Grim experimental | 3 | 52 | 0 | 0 | `BadPacketsD` plus `PacketOrderO` |

The module windows include every delay 0–6, hotbar and both offhand
arrangements, held pearl/charge input, held offhand input, rapid and explicit
reactivation, early/late/final-charge cancellation, missing items, cooldowns,
late item loss and three real reconnect timings. Each successful activation
recorded exactly one server pearl use and one wind-charge use. Cancellation and
unavailable-item cases use their declared partial/zero expectations. Every
module window recorded zero Grim flag lines.

Reports and raw evidence:

- Experimental summary: `build/pearl-anticheat-check/reports/fixed-experimental-verified/summary.json`
- Standard summary: `build/pearl-anticheat-check/reports/fixed-standard-verified/summary.json`
- Per-window Grim excerpts: `*-server.txt` in each report directory
- Outgoing packet traces: `*-packets.tsv` in each report directory
- Full logs/configuration: `server.log`, `grim-config.yml`, `grim-punishments.yml`
- Positive control: `positive-control-server.txt` and `positive-control-packets.tsv`
- Reproduction before fix: `reports/reproduced-experimental/zero-delay-packets.tsv`
- Corrected zero delay: `reports/fixed-experimental-verified/hotbar-delay-0-packets.tsv`

These no-flag observations apply only to Paper 1.21.11 build 132, Grim
2.3.75-2168f82, the recorded configurations and the tested loopback scenarios.
They are not a universal protection or an undetectability claim.

## Attached vanilla runtime follow-up — 2026-12-11

The actual EXE attached twice to vanilla Minecraft without a startup client
mod. Snapshots before and after the second attachment retain one activation
and the same 37 registered production hook groups. The test agent's tick
observer runs only after that comparison.

Those earlier matrices use isolated physical input in the disposable window:

| Configuration | Trials | Module flags | Incomplete sequences | Positive control | Result |
| --- | ---: | ---: | ---: | --- | --- |
| Standard | 55 | 0 | 0 | `BadPacketsD` | `NO_MODULE_FLAGS_OBSERVED`, native `PASS` |
| Experimental | 55 | 1 `BadPacketsR` | 0 | `BadPacketsD`, `PacketOrderO` | `FLAGS_OBSERVED`, native `FAIL` |

The experimental flag occurred in `charge-offhand-delay-5` and reported
`time=2011ms, lst=2073ms, positions=0`. The expected one pearl and one charge,
exact five-tick wire gap, and restored slot/view still passed in that window.
The flag remains counted as a module-window violation. It is not removed from
the report or treated as a positive control.

Those earlier reports are `reports/runtime-standard-verified` and
`reports/runtime-experimental-verified` under `build/pearl-anticheat-check`.
An earlier experimental run with 55 passing trials remains under
`reports/runtime-experimental-before-input-isolation`. The earlier failed
standard run remains under `reports/runtime-standard-observed-failure`.

The tested EXE, final rebuild hash and payload-byte comparisons are recorded in
[VERIFICATION.md](VERIFICATION.md#final-exe-rebuild--2026-12-11-1736-local).

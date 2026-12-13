Built by Olivia — https://discord.gg/TuYdwURgMH

# PearlCatch regression verification

## Final ownership/guard follow-up — 2026-12-11

The pending verification and EXE rebuild are complete. Local gameplay passes;
**both fresh attached-vanilla Grim matrices fail the no-flag criterion**.

| Exact rebuilt EXE / pinned Paper 1.21.11-132, Grim 2.3.75-2168f82 | Trials | Functional assertions | Sampled module flag lines | Unexpected sequences | Result |
| --- | ---: | ---: | ---: | ---: | --- |
| Standard | 55 | 519 | 35 | 0 | `FLAGS_OBSERVED`, native `FAIL` |
| Experimental | 55 | 519 | 11 | 0 | `FLAGS_OBSERVED`, native `FAIL` |

Standard counts 31 `TimerLimit`, three `Simulation`, and one `Timer`. Experimental
counts 11 `TimerLimit` lines; later captured excerpts contain 12, including one
line recorded after the earlier sample. Neither result is promoted to a pass.
Each run has zero baseline flags and detects its `BadPacketsD` positive control.
Expected throws, packet spacing, slot/view cleanup, cancellation, and reconnect
checks all complete. Both actual EXE attachments retain one activation and
38 production hook groups after duplicate attachment in desktop session 2.

The unchanged PearlCatch source retains its full **86-scenario / 1,021-assertion**
seeded pass. After the final AutoMace alignment change, five concurrent-module,
collision, ceiling, and server-rejection regressions pass again with 80 assertions.
AutoMace's separate final full run passes 43 scenarios and 1,793 assertions.

Final EXE: `launcher/dist/MatictfLauncher.exe`, 6,243,004 bytes. SHA-256:

```text
00a5561320f2b6cdeb8126b736b5358699c137c4a0613aa6e9559e416ba963ad
```

Payload build: `d8d0c1fdff5ad2a87e427ff1158ca5240e9a902f210c391f5fcd48d080f01fd7`.
Strict C++ build, 119 payload classes / 38 runtime hooks, bridge checks,
embedded JAR bytes, and every production class pass verification. Both live
matrices exercise this exact EXE; it was not rebuilt afterward.

Reports: `build/pearl-anticheat-check/reports/runtime-ownership-standard-20261211-final/`
and `runtime-ownership-experimental-20261211-final/`. Consolidated evidence:
`build/module-compatibility-review/final-verification.json`. Full flag windows,
timing observations, and remaining limits are in
[`the completed review`](../../build/module-compatibility-review/review.md).
The original server configuration is restored. No follow-up test remains running.

## Earlier artifact records

The entries below describe earlier artifacts. The ownership/outcome follow-up
and the fresh report are tracked in
[`build/module-compatibility-review/review.md`](../../build/module-compatibility-review/review.md).
Historical passing reports do not certify the changed payload.

The 2026-12-11 ownership/outcome follow-up passes the complete **86-scenario
seeded suite / 1,021 assertions**. Its retained evidence is under
`build/module-compatibility-review/improved-pearl-catch-results/`. New cases cover
menu cancellation, concurrent AutoMace/SilentAim, explicit interaction outcomes,
projectile collision, overhead obstruction, and simulated server rejection.
The seeded straight-up collision records no upward velocity boost; client
`THROWS_ACCEPTED` is independent of server spawn/collision outcomes.

2026-12-11, Windows x64, Java 21, Minecraft Java 1.21.11.

Before the change, `held-use-charge-selected` reproduced **one pearl and four
wind charges** from one activation. The module switched off, but vanilla item
use kept firing the held right-click with the restored wind-charge slot.
The failed assertion is recorded in
`build/pearl-catch-check/baseline-held-use-console.txt`.

PearlCatch now consumes vanilla item use during its sequence and keeps the same
held use consumed after completion or cancellation until release. Its own item
interactions still run directly. The existing one-shot completion and slot/view
restoration remain in place.

The updated suite passed **25/25 seeded in-game trials**. Server-side item-use
statistics confirm exactly one pearl and one wind charge for every successful
single activation, including held/queued right-clicks with either throwable
selected, either offhand arrangement, and zero or maximum charge delay. Manual
use works again after release; a separate explicit activation produces exactly
one further pair. Clearing item cooldowns every tick does not restart the module.
Cancellation, missing items, late item loss, cooldowns, and slot/view restoration
also passed. Paired reference throws retain matching launch velocities and
trajectories; server timing comparisons allow one tick for packet arrival.

Reports: `build/pearl-catch-check/results-seeded/result.txt` (`PASS`) and
`checks.txt`. The Gradle run now fails on a failed or missing fresh result.

`launcher/build.ps1` completed successfully, including strict C++ compilation,
bootstrap bridge isolation checks, and verification of 117 payload classes and
37 vanilla runtime hooks. The normal Fabric JAR and embedded runtime payload
were rebuilt from the same source.

The rebuilt EXE also passed the complete vanilla-game integration run. Its actual
runtime item-use hook blocks overlapping vanilla throws, keeps a held use
consumed after disabling, and restores manual use after release. All 195 module
tick/render checks passed (65 modules at default, minimum and maximum settings).
Repeat EXE attachment leaves activation and hook registration at one. Both
`build/runtime-check/results/result.txt` and `native-result.txt` contain `PASS`;
the disposable game exited normally.

Executable: `launcher/dist/MatictfLauncher.exe` (6,238,396 bytes).

- Payload build ID: `11c36d6867a549154e3a89fa50b394a2250fa26247efaf71996f21fd0a6f3254`
- Executable SHA-256: `A5FEC26CA312266FF6DC5F9C53A8D45B4483457737979EAF035A773B092CE580`
- Fabric JAR SHA-256: `74C7594AEA4F16D4C4695F0F2D3B51940EA072A66CE1268055CA6E164AFD5178`

These gameplay observations use a disposable integrated-server world.

The separate **2026-12-11 anticheat follow-up** tested the production module
against Paper 1.21.11 build 132 and unmodified Grim 2.3.75-2168f82 over TCP.
With experimental checks enabled, the zero-delay trial triggered `PacketOrderE`.
This disproves an undetectability claim. The default-delay trial recorded no
flags in either tested configuration. See [ANTICHEAT.md](ANTICHEAT.md) for the
complete per-trial results, positive controls, raw evidence and test limits.

## Attached-runtime verifier corrections — 2026-12-11

The final EXE test's launch timeout was a verification-session failure. A
desktop-launched Gradle wrapper reused a daemon in Windows session 0, which
created Minecraft outside the interactive desktop. The runtime wrapper now
uses `--no-daemon`, rejects session 0 before launching, and identifies its game
with a unique JVM token. It requires a Minecraft window in the verifier's
session and retains PID/session/window diagnostics. Cleanup only targets that
run's disposable process tree.

The separate test agent also needed `Can-Retransform-Classes: true` to observe
real game ticks. Its manifest now includes that permission; the bridge check
asserts the permission before exercising callbacks. Duplicate attachment is
checked by comparing the activation count and exact registered hook groups
before and after the second EXE invocation, before installing any test observer.

The first completed experimental run passed 55/55 trials through the attached
vanilla runtime, with zero measured module or baseline flags and a successful
`BadPacketsD` positive control. It retains one activation and 37 production hook
groups. That report is preserved under
`build/pearl-anticheat-check/reports/runtime-experimental-before-input-isolation`.

The corresponding standard run recorded four `TimerLimit` lines in the
pearl-offhand zero-delay window and later failed the missing-charge final
slot/view assertion. Its trace records a 199.5 ms tick gap followed by three
gaps below 10 ms. This report remains a failed observation under
`reports/runtime-standard-observed-failure`; it is not a passing result. The
original assertion did not record the actual slot or view, so its cause is not
established by that report.

The test now temporarily detaches physical keyboard/mouse callbacks from its
own disposable window while preserving scripted `KeyBinding` use. It restores
the callbacks before exit and retains the actual client state and packet trace
when an assertion fails. Production PearlCatch code and EXE bytes are unchanged
by these verifier corrections.

The standard rerun with input isolation completed **55/55 attached-runtime
trials**, with zero module flags, zero baseline flags, no incomplete sequences
and a successful `BadPacketsD` positive control. Both `native-result.txt` and
the game result pass under `reports/runtime-standard-verified`. Duplicate EXE
attachment preserved one activation and the same 37 registered production hook
groups. This passing rerun does not erase the retained earlier failed report.

The experimental rerun also completed all 55 trials with correct item-use
counts, tick-end gaps, slot/view restoration and reconnect cleanup. It recorded
one `BadPacketsR` flag in `charge-offhand-delay-5` (`time=2011ms, lst=2073ms,
positions=0`), so `reports/runtime-experimental-verified/result.txt` contains
`FLAGS_OBSERVED` and its native result remains `FAIL`. Its invalid-pitch positive
control was detected. The earlier experimental pass remains separate evidence;
the latest run does not pass the no-module-flags criterion.

## Final EXE rebuild — 2026-12-11 17:36 local

`launcher/build.ps1` rebuilt `launcher/dist/MatictfLauncher.exe` after the live
tests finished. Strict C++ compilation, bridge regression checks (including
test-agent retransformation), and verification of 117 payload classes and 37
runtime hooks all passed. PE resources 101/102 match the built payload/agent
bytes, and every compiled production class matches its payload entry. Test
classes remain outside the payload.

- Size: 6,238,396 bytes.
- EXE SHA-256: `1AC952A30270CEEEAF22C2C3274E87EC2AC7C8D3849D802A05556E6665ED54F5`.
- Payload build ID: `4245cf993de96e6e299a9115c9a9f72e8eeb8859faa4d19632f40fd3116fd875`.
- Build transcript: `build/pearl-anticheat-check/final-exe-rebuild.txt`.
- Payload comparison: `build/pearl-anticheat-check/rebuilt-payload-manifest.json`.

The live matrices exercised the preceding EXE with SHA-256
`51A3714D0FECB16EA69AA89196A99B278EA53876C4C563861E1A4B7C55D74D01`, preserved as
`build/pearl-anticheat-check/tested-MatictfLauncher.exe`. The final rebuild embeds
the same payload and agent bytes; its new PE file hash is recorded separately.

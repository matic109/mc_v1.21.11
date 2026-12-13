Built by Olivia — https://discord.gg/TuYdwURgMH

# AutoMace verification

## Final full follow-up — 2026-12-11

The final suite passes **43/43 scenarios and 1,793 assertions**, including all
seven shield cases. All **35/35 attacks** intersect at server attack receipt,
and all 35 following movements independently intersect at their own received
positions. The following look's ray from the older attack eye remains a separate
diagnostic and cannot amend the attack-receipt count.

Production requires an already emitted pose before attacking, projects the next
movement eye with a floor bound, and continues bounded target motion between
replicated updates. The verifier matches ordered movement fields across decoding
to exclude delayed setup from active rotation limits; it still checks the first
active movement, rejects unmatched active movements, and retains setup-inclusive
measurements. No extra movement packet is added by the attack guard.

Final evidence: `build/module-compatibility-review/final-auto-mace-results/`,
`final-auto-mace-summary.json`, and `final-auto-mace-console.txt`. The full Gradle
run exits successfully. The rebuilt payload passes 119-class / 38-hook checks.
After this change, five PearlCatch ownership/collision/rejection regressions
also pass, with 80 assertions.

These are integrated-server gameplay checks, including a simulated shield-bearing
server player. They do not verify AutoMace against a remote anticheat. The exact
EXE identity and fresh PearlCatch runtime/Grim observations are recorded in
[`build/module-compatibility-review/review.md`](../../build/module-compatibility-review/review.md).

## Earlier verification — 2026-12-10

This is the earlier artifact record. The 2026-12-11 guard/ownership follow-up
adds shield-player coverage and separates attack-receipt alignment from later
movement. Fresh results and remaining limits are tracked in
[`build/module-compatibility-review/review.md`](../../build/module-compatibility-review/review.md).

Runtime: Windows x64, Temurin Java 21, Minecraft 1.21.11, Fabric Loader 0.20.1,
Fabric API 0.141.4+1.21.11. Game trials use a disposable offline singleplayer
world and real integrated-server entities and packets.

Reproduce the build, launcher hook checks and full game suite from the project root:

```powershell
.\gradlew.bat --offline --console=plain --init-script tools/auto-mace-check/init.gradle --init-script launcher/runtime-check.init.gradle build checkRuntimeBytecode checkRuntimeBridge runAutoMaceCheck
```

The game writes `build/auto-mace-check/results/result.txt` and `checks.txt`.
The final combined run's Gradle/client output is retained in
`build/auto-mace-check/final-run.log`.

The final combined command passed: **36 game trials, 1,379 assertions, zero
failures**. The result file contains `PASS`. Silent trials preserve camera input
on every observed tick and return the server look to the camera after landing.
Packet checks confirm normal attack/swing order, no added movement packets,
no duplicate look updates, and configured speed/acceleration limits. Silent yaw
wrap and a full manual camera revolution also pass without a yaw snap.

Visible and silent aiming produced matching damage and attack fall distance in
each comparable trial. Every successful drop produced exactly one server hit:

| Trial | Visible damage | Silent damage | Fall distance at attack, both modes |
| --- | ---: | ---: | ---: |
| Stationary | 53.3 | 53.3 | 14.554 |
| Directly below | 53.3 | 53.3 | 14.554 |
| Strafing right | 53.3 | 53.3 | 14.554 |
| Strafing left | 53.3 | 53.3 | 14.554 |
| Vertical motion | 53.3 | 53.3 | 14.554 |
| Smooth profile, short drop | 31.7 | 31.7 | 4.063 |

The production menu row builder and card height checks pass: Aim Assist off
removes all dependent controls from rendering and click rows, retains its master
switch and slam controls, and shrinks the card. Turning it back on restores all
rows and the original height. Hidden values survive a production profile save
and reload. Walls, range/FOV limits, invalid numeric settings, disabled aim/module
states, missing maces, slot restoration and a competing SilentAim module are
covered by the game trials.

Build verification passes for the Fabric mod and Windows launcher. The launcher
checks verify 117 payload classes and 37 vanilla hooks, including the new
movement-packet method's entry/return hooks. Bootstrap bridge isolation checks
also pass. These are bytecode/bridge checks; this run does not attach the EXE to
a live production game.

The Windows launcher was rebuilt with `launcher/build.ps1`, including strict C++
warnings. Its `--build-id` result matches the embedded payload build:

```text
922e6dcdb79e00be32f000713e8dce9c8017c0443181337b0b10dcb5e9cc1567
```

Artifacts and SHA-256 digests, with paths relative to the project root:

```text
a0eb25acb64d5a63b24ab4abc1f64bb9b87e690a0fd12d3caa79cce2a9fe2974  build/libs/matictf_client.jar
5db33fbeca6facad00aa78b58c3ee5527e2f373d6095c144d62bf7a84e9e5130  launcher/dist/MatictfLauncher.exe
```

The Fabric JAR contains the production AutoMace class and Fabric manifest and
excludes the `dev/mccheat/check` test harness.

Game targets are cows with enlarged health so real damage, attack count and
hit timing remain measurable. The checks do not cover shielded player stun
sequences, public-server latency, directional player input under an external
movement check, or private anticheat decisions. See
[the public anticheat notes](anticheat-notes.md) for dated sources and the
limits of claims about PvPHQ, Minemen Club and PvP Club.

# PearlCatch in-game check

Run with Java 21 from the project root:

```powershell
.\gradlew.bat --offline --init-script tools/pearl-catch-check/init.gradle runPearlCatchCheck
```

This opens Minecraft 1.21.11 with a disposable offline profile and superflat
singleplayer world. The world, options and configuration stay under
`build/pearl-catch-check/run`; installed Minecraft instances are untouched.
The client exits after writing `build/pearl-catch-check/results-seeded/result.txt`
and `checks.txt`. Gradle fails if the game reports a failed assertion or exits
without a fresh passing report.

The check observes server-side item-use statistics and actual pearl trajectories.
It compares launch physics with a reference using the same scheduling contract,
exercises every integer charge delay from 0 through 6, both offhand arrangements, unavailable items, cooldowns,
cancellation and item loss during the delay, and confirms slot/view restoration.
Held and queued right-click checks cover both selected throwables, both offhand
arrangements and zero-delay throws. They count server-side uses beyond the normal
item cooldowns, check that releasing right-click restores manual use, and check
that only an explicit second activation starts another pearl/charge pair. A
no-cooldown trial confirms completion never relies on item cooldowns to stop.
The held-charge regression reproduced one pearl and four wind charges from a
single activation before the fix. It expects exactly one of each after the fix,
even while the original use press remains down after completion.
Zero is retained for existing profiles and means a one-tick minimum. Same-tick
hotbar throws conflict with vanilla slot/use ordering. Each sequence freezes its
delay on activation; restoration follows the final throw on the next tick.
The integrated suite includes a full delay × inventory/held-input matrix,
rapid reactivation and cancellation after the final charge. Reference comparisons
use the new minimum delay explicitly; they do not claim unchanged zero-delay timing.
Additional trials verify client outcome codes, cancellation when a menu opens,
AutoMace/SilentAim action ownership during a fall, direct vanilla projectile
collision dispatch, overhead obstruction, and a simulated server rejection of the charge.
`THROWS_ACCEPTED` records client interaction acceptance. It does not confirm a
server projectile spawn, collision, or upward boost; those are separate server
observations in the report.

In the observed seeded vanilla 1.21.11 collision, the pearl hit the wind charge
and its largest upward velocity increase was zero. A collision is therefore
not evidence that this version launches the pearl higher. The overhead case
also accepts both interactions while the pearl hits the ceiling instead.

The default run fixes the random seeds used for vanilla projectile spread. It
asserts identical starting velocities, exact outgoing tick-end gaps, and
matching pearl trajectories for pairs with equal server arrival gaps in
reference/module shots. A development-only mixin controls
the seeds; it does not change projectile power, spread or physics. Add
`-PpearlCheckSeeded=false` to exercise ordinary random spread instead; that report
is written under `build/pearl-catch-check/results`.

To run specific trials, append e.g.
`'-PpearlCheckTrials=held-use-charge-selected,manual-use-after-release'`.

Recorded regression results and artifact hashes are in [VERIFICATION.md](VERIFICATION.md).

The separate [local Grim check](ANTICHEAT.md) runs against an actual Paper
server and records detection results. The integrated-server regression suite
above does not load an anticheat.

With the pinned loopback server already running, run each configuration separately:

```powershell
.\tools\pearl-catch-check\verify-anticheat.ps1 -Mode Standard
.\tools\pearl-catch-check\verify-anticheat.ps1 -Mode Experimental
```

The wrapper verifies the installed Grim JAR checksum, changes only the
experimental-checks switch, reloads Grim and fails on module flags, incomplete
expected sequences, packet-order assertions or a missing positive control.
The 55-trial TCP suite includes three vanilla baselines, delays 0–6, both hands,
held use, two reactivation timings, three cancellation timings, item loss,
cooldowns and three real disconnect/reconnect timings. Deliberate cancellations
expect 0/0 or 1/0 uses; those are recorded separately from incomplete sequences.
Packet TSV files capture slot, use, swing, movement and tick-end writes without
editing packets. `wire_tick` comes from actual tick-end packets; `client_tick`
is a sampled callback counter and can advance while the network thread writes.

After the Fabric in-game checks, build and test the actual launcher from the
logged-in Windows desktop, with the pinned loopback server already running:

```powershell
.\launcher\build.ps1
.\tools\pearl-catch-check\verify-runtime.ps1 -Mode Experimental -Run reports/runtime-experimental-verified
.\tools\pearl-catch-check\verify-runtime.ps1 -Mode Standard -Run reports/runtime-standard-verified
.\tools\pearl-catch-check\verify-payload.ps1
```

The runtime test launches vanilla, attaches the supplied EXE twice, then drives
the same TCP suite through the activated production payload. Its test-only
observer executes after real game ticks and verifies a single activation count.
Its separate agent manifest enables class retransformation, which the bridge
regression checks before installing the observer.
The wrapper uses `--no-daemon` so a Gradle daemon from a Windows service session
cannot launch the game outside the desktop. A unique JVM token identifies the
owned game; attachment waits for its Minecraft window in the verifier's session.
Session 0 is rejected immediately. `launch-diagnostics.json` records the session,
PID and window handle, including on launch failures. Runtime snapshots before
and after duplicate attachment must retain the same activation count and exact
registered hook groups. `-Mode` selects and reloads the Grim experimental switch;
each result directory retains the tested configuration and artifact hashes.
The game temporarily detaches its physical input callbacks while preserving the
scripted `KeyBinding` presses. This keeps desktop pointer movement and hotkeys
out of slot/view assertions; callbacks are restored before the disposable game
exits. Failed assertions retain the exact client state and `failure-packets.tsv`.
The test does not synthesize ticks or install the client as a startup mod. Payload
verification reads PE resources 101/102 and compares their complete bytes with
the built JARs, then checks every compiled production class against the payload.
The JSON manifest records source and artifact hashes. Test agents, packet
capture and the invalid-pitch control stay outside the shipping payload.

Summarize a retained TCP report, including each flag window:

```powershell
python tools/pearl-catch-check/summarize.py build/pearl-anticheat-check/reports/fixed-experimental-verified
```

The integrated regression also checks exact outgoing use counts and tick-end
gaps. Server processing can batch adjacent client ticks; a trajectory pair
with unequal server arrival gaps is marked `NOT_COMPARED`, while identical
launch velocities and the exact outgoing schedule remain mandatory assertions.

The test source set and entrypoint are excluded from a normal `build`. These
checks validate local Minecraft behavior; they do not certify compatibility with
third-party anticheat plugins or provide a guarantee against bans.

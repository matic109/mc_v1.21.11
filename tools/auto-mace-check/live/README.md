Built by Olivia — https://discord.gg/TuYdwURgMH

# AutoMace dedicated-server verification

This harness uses **two running vanilla 1.21.11 clients**, each attached by
the specified shipping EXE, and a separate dedicated Paper server. It
uses disposable offline identities over **127.0.0.1 only**. It never
connects to multiplayer hosts outside loopback. Official download and
documentation endpoints are separate HTTP requests.

The target raises a real shield using normal client input. Movement and
baseline combat use scripted vanilla `KeyBinding` input. **These are
scripted vanilla baselines, not human manual baselines.** Human manual
baseline coverage must be recorded separately and must not be claimed
from these runs.

The test agent observes ticks after the real client tick. It never
synthesizes a tick and never replaces the AutoMace implementation. The
EXE is attached twice and runtime snapshots must retain one activation
and the exact same hook groups. The source set, agent and server
observer stay outside the shipping payload.

Use Java 21 and the logged-in Windows desktop. Session 0 dispatches a
temporary interactive scheduled task to that desktop. Run directories
are unique and existing reports are never overwritten.

```powershell
python tools/auto-mace-check/live/prepare.py
./tools/auto-mace-check/live/build-observer.ps1
./gradlew.bat --offline --console=plain --no-daemon -I launcher/runtime-check.init.gradle runtimeCheckJar
./gradlew.bat --offline --console=plain --no-daemon -I launcher/runtime-check.init.gradle exportRuntimeVanilla
python tools/auto-mace-check/live/run.py --name unique-grim --anticheat grim --exe C:/absolute/path/to/MatictfLauncher-AutoMace.exe
python tools/auto-mace-check/live/analyze.py build/auto-mace-live/reports/unique-grim
python tools/auto-mace-check/live/run.py --name unique-ncp --anticheat ncp --exe C:/absolute/path/to/MatictfLauncher-AutoMace.exe
python tools/auto-mace-check/live/analyze.py build/auto-mace-live/reports/unique-ncp
```

`--quick` selects the initial stationary, shield and correction probes,
with the same two scripted vanilla baselines and positive control.
It is not equivalent to the complete matrix.
`--cases` selects named module cases for a diagnostic run. The analyzer
requires all 25 ordinary cases before either full-matrix criterion can pass.
`--baseline-cases` and `--latency-cases` similarly select partial diagnostic
cases (`none` skips that group). `--baseline-weapon axe` changes only the
baseline weapon for a recorded movement comparison; it is not a final matrix.

The test agent also observes the production decision point immediately before
pending-follow-up/attack handling. `opportunities.jsonl` records the exact
received and projected ray predicates, dispatched pose, fall qualification,
latency, motion estimate, cooldown and ownership state. The observer uses
read-only reflection and does not change decisions. It and its extra runtime
hooks remain outside the shipping payload. Any observer error is retained in
`diagnostic-error.txt` and invalidates diagnostic coverage.
The scripted moving baseline retains its already-dispatched look before queuing
the next ordinary mouse click. It refreshes vanilla crosshair selection against
that look; a future movement look cannot validate an earlier attack.

The dedicated server binds 127.0.0.1:25619 (Grim) or :25629 (NCP).
RCON/query are disabled. A test-only server plugin reads console commands
from its local command file; game players receive no command permissions.
The ordered TCP relay binds 127.0.0.1:25639. Its 50 ms one-way delay and
deterministic ±15 ms jitter apply independently to read chunks in both
directions. This is **byte-stream shaping**, not an IP-level WAN model;
per-chunk requested and actual delays are retained in `network.jsonl`.
The relay reads independently of delayed writes, using a bounded queue and
ordered absolute release deadlines. Later chunks cannot overtake earlier
chunks when jitter shortens their delay. Each trace includes its scheduled
release deadline as well as its actual release time.
Backpressure can produce more than the requested latency. No production
module randomization is introduced. The reduced-rate case requests 10
TPS, and actual server/client tick gaps remain measurements in the traces.

Each trial has distinct setup, baseline/active and cleanup windows.
The invalid-pitch positive control runs last, in isolated windows, with
AutoMace disabled. Log and trace timestamps are monotonic nanoseconds;
`windows.jsonl` additionally maps window changes to UTC/Unix time.
Every observed flag is retained, including flags in startup, setup,
cleanup, and immediately adjacent to a marker. The analyzer never
subtracts boundary flags or treats timing observations as proof of cause.
Only the injected attacker's invalid-rotation check is isolated as the
positive control. Ordinary timing/movement checks remain failures even when
they occur inside that control's window. Unexpected swings and movement ticks
also fail; extra movement requires a recorded teleport acknowledgement or a
PearlCatch item-look sequence.

`server/plugins/MaceObserver/observations-*.tsv` contains ordered decoded
receipt, server tick durations, outgoing correction packets, and actual
Paper pre-attack/damage events. The main-thread `PRE_ATTACK` event records
the server eye, rotation, hitbox, ray/reach/visibility, weapon, slot, fall,
and cooldown before vanilla combat. An earlier Netty receipt followed by
a scheduled `ATTACK_OBSERVATION` is explicitly a later diagnostic and
cannot overwrite that event's attack-time result. Packets cancelled by
an anticheat before vanilla dispatch can have a receipt without a
`PRE_ATTACK`; that is not a successful attack. Damage is recorded even
when cancelled, and health changes remain a separate measurement.

NCP's documented `IStats`/`IFirst` observer records check failures before the
official violation-frequency hook can stop further hook processing. Observer
version 2 records predicted/observed movement and the queued velocities, and
returns **false**, preserving normal violation processing and enforcement. The
earlier ordinary observer could miss failures consumed by violation-frequency;
its retained zero counts are observations with that limitation. No
check threshold, cancellation, setback or ban action is weakened.
`MOVEMENT_RESULT` additionally records the monitor-stage movement result and
NCP's latest predicted/observed vertical displacement, friction and queued
velocity on successful as well as failed moves. These are read-only observations.
Relative entity-movement packets retain their entity IDs and decoded deltas.
Server and client `gc.log` files retain JVM pauses and safepoints; these timing
records do not by themselves establish a flag's cause.

Client `packets-*.tsv` retains outgoing packets and incoming replication,
including every selected-slot change, attack, swing, movement, tick-end,
and correction. `ticks.tsv` records actual gaps. Complete server logs,
plugin settings, permissions, source/artifact digests and both failed
and completed reports belong with the result. `analysis.json` keeps
functional checks, no-flag observations and positive-control results
separate; a completed matrix with flags remains a completed failure.

Before latency cases, the driver requires a fresh player-list latency update
received after profile activation for both clients, with a reported RTT in the
profile's expected range. `latency-readiness.json` retains that prerequisite.
A cached ping from direct loopback cannot qualify a shaped-latency case.
Each run snapshots its driver sources and records source changes detected at
cleanup. Later harness revisions must be identified separately and the affected
measurements repeated with the revised inputs frozen.

Regression reproduction, with fresh output paths:

```powershell
./gradlew.bat --offline --console=plain --no-daemon -I tools/auto-mace-check/init.gradle -PautoMaceOutput=build/auto-mace-live/regression-unique runAutoMaceCheck
./gradlew.bat --offline --console=plain --no-daemon -I tools/pearl-catch-check/init.gradle -PpearlCheckOutput=build/auto-mace-live/ownership-unique '-PpearlCheckTrials=falling-with-auto-mace,falling-with-silent-aim,verified-projectile-collision,overhead-obstruction,server-rejects-charge' runPearlCatchCheck
./launcher/build.ps1 -OutputName MatictfLauncher-AutoMace.exe
./tools/pearl-catch-check/verify-payload.ps1 -Executable launcher/dist/MatictfLauncher-AutoMace.exe -Output build/auto-mace-live/final-payload.json
```

The integrated AutoMace regression also retains `opportunities.jsonl` at the
production decision point and ordered `client-packets.jsonl`. These read-only
observers are test mixins excluded from the shipping payload. They retain the
latency, replicated motion, dispatched pose and separate received/projected ray
predicates, including opportunities where no attack was allowed.

Build the EXE before live verification; leave its bytes
unchanged afterward. A production edit requires rebuilding and rerunning
the affected checks. No result establishes universal undetectability.

`verify-final.ps1 -Stamp <unique>` runs the regression, five affected
PearlCatch cases, separate EXE rebuild, payload verification, and both
dedicated-server matrices sequentially. Use a fresh stamp. Production and
test sources must remain frozen throughout that command. Its final JSON
records completion independently of functional and no-flag outcomes.
Previously tested executables, when present, are preserved. Missing historical
executables are reported as absent; rebuilding does not recover their tested identity.

The current wrapper defaults to three complete runs per installed anticheat using
the same separately built EXE. A fresh invocation is:

```powershell
python tools/auto-mace-check/live/checkpoint.py checkpoint-<unique>
./tools/auto-mace-check/live/verify-final.ps1 -Stamp <unique> -PlatformInput -MatchedPose -Repeats 3
python tools/auto-mace-check/live/report.py --stamp <unique> --runs final-grim-<unique> final-ncp-<unique> final-grim-<unique>-repeat-2 final-ncp-<unique>-repeat-2
```

`--matched-pose` uses the same yaw for every launch-platform input tap, then
restores the requested case rotation before support removal. Launch state is
recorded. It is a fixture revision and must not be silently equated with older
matrices that tapped at different baseline/module yaw values.

The server observer also registers a passive Grim API `FlagEvent` listener.
It returns the incoming cancellation value unchanged. The invalid-pitch
control must be detected through this listener; console silence alone cannot
qualify a run. NCP retains its passive `IStats`/`IFirst` hook. The analyzer
records flagged module trials / total separately from console-line counts,
passive-event counts and successful functional cases. Ordinary setup, cleanup,
baseline, target-player and reconnect-window violations remain failures.

`correlate.py <run-directory>` retains dispatch/decision/server context for
every attack and client/server context around every passive ordinary failure.
It refuses existing output paths. Context ordering alone does not assert cause.
Removed-hook vanilla controls have no production decision callbacks; only
that explicitly selected control may omit `opportunities.jsonl`.

New measurements use passive log format 2. Client observations are queued to
a bounded writer so disk writes do not run on the game or network threads.
Overflow or writer failure invalidates the run. The desktop shutdown sends
separate revision/stop properties, removes the packet producer, drains the
writer, and waits for `driver-complete.txt` before terminating the JVM. Both
clients must produce `passive-log.json` with `complete=true` and equal
`submitted`/`written` counts. Missing receipts invalidate functional/coverage
acceptance. Skipped live `state.json` replacements are counted separately;
the complete `states.jsonl` history remains required evidence. Earlier runs
without receipts remain retained with their original format and limitations.

New server observations use `server_log_format=1` and the same bounded queue
principle. Packet, pre-attack, damage and flag callbacks do not perform disk writes.
Shutdown first removes packet producers, then drains the writer and records
`server-passive-log.json`. Missing counts, overflow, a mismatched observation
filename or incomplete drains reject acceptance. Frozen input/configuration hashes
are compared at cleanup. Official checks and their cancellation stay unchanged.

Profile replacement on Windows retries transient read sharing failures five times,
with each retry retained in the network trace. A persistent failure closes the
connection and remains an error; it never falls back to an old latency profile.
Readiness receipts retain both client states even when readiness times out.
Scripted vanilla aiming records its independent withholding reason without
substituting AutoMace aiming or converting an unissued click into a success.

New runs default to `--drop-mode supported`: the attacker stands on a launch
platform, emits ordinary grounded movement, and falls when support is removed.
Use `--drop-mode teleport` to reproduce the historical airborne teleport.
`--drop-mode walk` leaves the support intact and walks off it through vanilla
input for a fixture comparison. `--remove-production-hooks` is an explicitly
partial vanilla control: the production EXE is attached and snapshotted, then
its hooks are removed while the independent test observer remains. This
control requires `--cases none --latency-cases none` and cannot establish
production compatibility. Both choices and their actual input are recorded.
`--platform-input` adds one real grounded input tick and waits for its natural
stop before the supported drop. It is a separate fixture comparison; the input,
release time, positions and effective choice remain recorded. The build wrapper
passes it only when explicitly invoked with `-PlatformInput`.
The selected mode is retained in each summary. Enforcement remains active;
the harness never invokes an anticheat data-reset or exemption command.
`--recover-movement` reconnects a client before its next case after a recorded
NCP movement failure, using the same attached JVM. The failure, its full hook
record, the reconnection and all earlier results remain in the evidence. This
mode permits later triggers to be exercised; it does not establish compatibility
through uninterrupted sessions. The final verification pipeline enables it for
NCP. Omit the option to reproduce the continuous-session diagnostic.

The wrapper returns a failing exit code for incomplete or rejected acceptance.
`check-acceptance.ps1` exercises its actual acceptance function against independent
completion, coverage, function, flag and positive-control failures.

PearlCatch cancellation uses an armed client-thread descent trigger before
`ClientFeatures.tick` checks action ownership. Its trigger timestamp and player age
are retained in every subsequent state. Axe-follow-up interruption is armed on the
server before the drop and scheduled directly from the observed axe opener.
These are revised fixtures; previous file-polling results remain historical.
The positive control replaces one ordinary outgoing look with an invalid pitch;
it does not add a second movement packet.

Each new run records bounded JFR recordings and passive host memory/process counters.
`timing-review.py <run-directory>` joins ordinary flags with tick gaps, counters and
JFR events; correlation remains separate from a demonstrated cause. Recordings are
test artifacts and never enter the shipping payload.

An NCP movement-model candidate can be built with
`python tools/auto-mace-check/live/ncp-model/build.py --stamp <unique>`. Its receipt
can be passed to `run.py --anticheat ncp --ncp-model <candidate.json>` to create a
separate local server. The modified codec, correction and hidden-air prediction
paths are explicitly local candidates; official NCP JARs/configurations remain
preserved. Method-level captured examples alone do not establish integration or
full-matrix acceptance.
`--invalid-movement-controls` is a partial diagnostic that changes one ordinary
movement per selected axis to an impossible displacement. Detection is recorded
separately; these deliberately invalid movements remain ordinary acceptance
failures and never enter the final full matrices.

`verify-final.ps1 -Stamp <unique> -PlatformInput -MatchedPose -Repeats 3 -NcpModel
<candidate.json>` additionally runs the explicitly local model three times, beside
three official Grim and three official NCP matrices. Official and local results
retain distinct names and server directories.

Reused server folders retain earlier observer files. Each new summary
lists the observation files created by that run; the analyzer restricts
its findings to that list. Earlier raw files remain available. Ownership
cases require observed ownership, and interruption cases require an axe
opener before the interruption. Missing triggers are `NOT_EXERCISED`.

The desktop driver starts Java directly from an exported official vanilla
classpath, so two extra Gradle daemons do not remain resident during play.
Each run uses unique game directories. The clients request 384 MiB heaps,
two visible processors, G1 GC, 640×360 windows, a two-chunk view and 30 FPS.
The complete effective options and actual tick gaps are recorded. No game
tick pacing or movement packet timing is modified by these resource settings.

The server requests a 512 MiB heap and two visible processors. It and both
clients use G1; earlier Serial-GC runs remain retained with their original
driver snapshots and measured safepoints. Server commands
and client revisions are acknowledged before proceeding. `controls.jsonl`
retains every requested control change. The correction baseline uses an axe
click through vanilla input, followed by the same server correction as the
module case. Cleanup teleports players to the floor, with all flags retained.
Before the next ordinary case, disconnected clients reconnect using their
existing attached JVMs. Module settings are disabled before reconnecting.
`reconnections.jsonl` records each recovery. Kicks, flags and failed cases
remain part of the report; reconnecting does not convert them into passes.
NCP recovery waits six seconds before reconnecting, respecting the official
configuration's five-second relog timeout.
The driver explicitly closes the existing vanilla network connection before
unloading its world. Reconnection waits for the server's recorded quit event;
local world absence alone does not establish that the server slot is free.
`reconnection-attempts.jsonl` retains each attempt after that acknowledgement,
including attempts that do not reach a loaded connection. Server join/quit
snapshots and the successful recovery records identify both ends of the change.
An EXE resource-load timeout gets one retry after ten seconds. The original
timeout and retry logs remain separate. Duplicate-attachment snapshots still
must show exactly one activation before a game participates in combat.

Package a completed evidence collection and its unchanged measured EXE with:

```powershell
python tools/auto-mace-check/live/package.py --report build/auto-mace-live/report-unique --output launcher/dist/AutoMace-Evidence-unique.zip
```

The archive includes hashes for every packaged file, retained failed reports,
configurations, raw observations, source and reproduction inputs. Game worlds,
game caches and downloaded official server/plugin JARs are excluded. The tool
verifies CRCs and file hashes after writing and refuses existing output paths.

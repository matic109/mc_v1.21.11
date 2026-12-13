Built by Olivia — https://discord.gg/TuYdwURgMH

# PearlCatch reliability verification

The 2026-12-12 evidence belongs to `build/pearl-reliability-review/20261212/`
and all retained reports under `build/pearl-anticheat-check/reports/`, including
`reliability-*`, `acceptance-*-20261212-traced-*` and
`acceptance-*-20261212-v2-*` attempts.
The older `final-verification.json` and its reports remain historical evidence.
Use the final evidence report in the new directory for completed results and
the exact tested executable hash. A build or a client-accepted use alone is
not an anticheat or gameplay pass.

The dated report is [`review.md`](../../build/pearl-reliability-review/20261212/review.md).

## Production corrections

The duplicate-start-callback regression reproduces an unmodified module sending
the second use after two wire ticks when the configured delay is six. The
corrected module advances at most once per player age/world/player identity.
A repeated callback cannot advance the countdown, restore a just-used slot, or
drop shared ownership. Cancellation during the same age is latched for cleanup
after the tick boundary. Disconnects clear the identity guard.

PearlCatch's toggle is a transient activation. Profile snapshots store it false,
and loading an old profile containing true clears it. Its configured delay,
keybind, other module toggles, and live activation remain independent. Keybind
activation and automatic completion no longer synchronously save profiles.
The profile regression proves the former restart replay and checks the fixed
snapshot and legacy-load behavior. Runtime profiling observes former profile
writes on the render thread; it does not establish that those writes caused
any historical Grim violation.

Both throws still use vanilla `interactItem`, slot synchronization, sequence
allocation, swing behavior, movement emission and tick-end emission. No packet
or delay is added to repair a flag. Zero retains the existing minimum one-tick
charge delay; delays one through six retain their configured wire-tick gap.

## Observation and verdicts

The test-only Paper plugin records unchanged decoded packets before and after
Grim's checks, including canceled packets, PONG identifiers, server ticks,
projectile launch UUIDs, per-tick projectile positions/velocities, collision
events, pearl teleport events, and Grim flag events. Its writer runs outside
the server and Netty threads. Paper can fire a launch event again when a saved
pearl resumes after reconnect; repeated UUIDs are logged as resumed projectiles,
not additional creations. The initial observer's failed attempts are retained.

The client observer records actual outbound writes and flushes, complete move
fields, every packet type, and wall/monotonic clock anchors. Ordinary observation
leaves packets unchanged. The separate detection control changes one existing
look packet's pitch to 100 after Minecraft's entity pitch clamp, preserving its
position fields and order within the tick. Server projectile counts are asserted separately from item
statistics and client use counts. Collision counts, positive vertical-velocity
changes and teleports remain separate measurements; collision is not a boost.

All setup, cleanup, baseline and ordinary trial flags fail acceptance. The
intentional invalid-pitch detection control follows the ordinary windows and
must be detected. Full run logs and sampled per-window flags are retained
separately; late lines cannot change a failure into a pass. An unrelated check
in the control window also fails acceptance. Passive flag events are audited
even when no console alert is printed, and only the expected pitch violation
following the observed invalid movement qualifies as the detection control.
Historical logs
without monotonic anchors cannot identify an exact causative packet. Their
one-second console timestamps and missing server event observations are explicit
limits, not grounds for removing flags.

Stress cases compare ordinary input and module activation with 100 ms one-way
latency plus deterministic 25 ms jitter, an explicit 350 ms client-thread stall,
and a server tick rate of 10. The ordered loopback relay changes delivery time
only. These conditions are verifier fixtures and are excluded from the shipped
payload. A run must actually exercise a case before it counts toward coverage.

## Reproduction

From the repository root, with Java 21 and the existing accepted local Paper
setup, capture a fresh identity before changing source or replacing outputs:

```powershell
python tools/pearl-catch-check/capture-evidence.py build/pearl-reliability-review/fresh-before
.\tools\pearl-catch-check\build-observer.ps1
```

With the disposable Paper server stopped, copy
`build/pearl-reliability-review/PearlObserver.jar` to
`build/pearl-anticheat-check/server/plugins/PearlObserver.jar`, then start it:

```powershell
java -Xms512M -Xmx1G -jar ../downloads/paper-1.21.11-132.jar --nogui
```

The command above runs from `build/pearl-anticheat-check/server`. Run the
following from the repository root on the logged-in Windows desktop:

```powershell
.\gradlew.bat --offline --no-daemon --console=plain --continue -I tools/auto-mace-check/init.gradle -I tools/pearl-catch-check/init.gradle -I launcher/runtime-check.init.gradle build checkPearlProfile checkRuntimeBridge checkRuntimeBytecode runAutoMaceCheck runPearlCatchCheck -PpearlCheckOutput=build/pearl-reliability-review/fresh-pearl -PautoMaceOutput=build/pearl-reliability-review/fresh-mace
.\launcher\build.ps1 -OutputName PearlCatch-reliability-20261212.exe
.\tools\pearl-catch-check\verify-payload.ps1 -Executable launcher/dist/PearlCatch-reliability-20261212.exe -Output build/pearl-reliability-review/fresh-payload.json
.\launcher\verify.ps1 -SkipBuild -ExecutablePath launcher/dist/PearlCatch-reliability-20261212.exe -ResultsPath build/pearl-reliability-review/fresh-runtime
```

For the stress matrices, start the relay in another console before the matrices:

```powershell
python tools/auto-mace-check/live/proxy.py build/pearl-anticheat-check 25579
```

Run these in order in the verification console. Each stamp runs standard and
experimental modes sequentially; both executables receive the same 100 trials:

```powershell
.\tools\pearl-catch-check\run-matrices.ps1 -Stamp fresh-candidate -Executable launcher/dist/PearlCatch-reliability-20261212.exe -Stress
.\tools\pearl-catch-check\run-matrices.ps1 -Stamp fresh-baseline -Executable launcher/dist/PearlCatch-baseline-20261212.exe -Stress
python -m unittest discover -s tools/pearl-catch-check -p test_evidence.py -v
```

Use a new stamp/destination for each attempt. The runtime verifier tests the
given EXE without rebuilding it, confirms duplicate attachment retains one
activation and identical production hook groups, and records artifacts and
configuration hashes. It restores the original Grim configuration and 20 TPS.
Stop the owned relay and stop Paper through RCON. Retain Paper's complete log
and the observer files after the server process exits, so shutdown remains
part of the audit. Then remove only this test's observer plugin if returning
to the pre-test setup:

```powershell
.\tools\pearl-catch-check\rcon.ps1 -Command stop
```

These commands do not certify another server, anticheat version, configuration,
network condition, or executable. No universal undetectability is claimed.

### Reproduce the two before/after defects

Run the corrected-source checks with fresh output directories:

```powershell
.\gradlew.bat --offline --no-daemon --console=plain --continue -I tools/pearl-catch-check/init.gradle checkPearlProfile runPearlCatchCheck -PpearlCheckTrials=duplicate-start-callback -PpearlCheckOutput=build/pearl-reliability-review/reproduce-after-duplicate -PpearlProfileOutput=build/pearl-reliability-review/reproduce-after-profile
```

To reproduce the failures, copy the current sources and verifier into a new
disposable directory, then replace only the three production files from the
frozen initial source. The live workspace is not changed:

```powershell
$defectCopy = Join-Path $PWD 'build\pearl-reliability-review\reproduce-before-source'
if (Test-Path -LiteralPath $defectCopy) { throw 'Choose a fresh reproduction directory' }
New-Item -ItemType Directory -Path $defectCopy | Out-Null
foreach ($inputName in @('src','launcher','tools','gradle','configs','build.gradle','settings.gradle','gradle.properties','gradlew.bat')) {
    Copy-Item -LiteralPath $inputName -Destination $defectCopy -Recurse
}
Add-Type -AssemblyName System.IO.Compression.FileSystem
$beforeInputs = [IO.Compression.ZipFile]::OpenRead((Join-Path $PWD 'build\pearl-reliability-review\20261212\before\inputs.zip'))
try {
    foreach ($sourceName in @('PearlCatchModule','ModConfig','ClientFeatures')) {
        $entryName = 'src/main/java/dev/mccheat/' + $sourceName + '.java'
        $entry = $beforeInputs.GetEntry($entryName)
        [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, (Join-Path $defectCopy $entryName), $true)
    }
} finally { $beforeInputs.Dispose() }
Push-Location $defectCopy
try {
    .\gradlew.bat --offline --no-daemon --console=plain --continue -I tools/pearl-catch-check/init.gradle checkPearlProfile runPearlCatchCheck -PpearlCheckTrials=duplicate-start-callback -PpearlCheckOutput=build/reproduced-duplicate -PpearlProfileOutput=build/reproduced-profile
} finally { Pop-Location }
```

The before run should fail the profile snapshot assertion and report a two-
boundary gap for a configured delay of six. The after run should pass both.
An integrated server may receive the uses with a different tick gap; the exact
scheduling assertion uses outgoing vanilla tick-end boundaries.

### Aggregate retained evidence

After the matrices and owned server shut down, archive the complete server log
as `build/pearl-reliability-review/20261212/server-final.log` and the observer
TSVs under `build/pearl-reliability-review/20261212/server-observer-final/`.
The per-run snapshots remain retained. Generate each synchronized report from
the full observer archive, then aggregate:

```powershell
foreach ($attempt in @('acceptance-candidate-20261212-v2-standard','acceptance-candidate-20261212-v2-experimental','acceptance-baseline-20261212-v2-standard','acceptance-baseline-20261212-v2-experimental')) {
    python tools/pearl-catch-check/correlate-evidence.py ('build/pearl-anticheat-check/reports/' + $attempt) --observer-dir build/pearl-reliability-review/20261212/server-observer-final
}
python tools/pearl-catch-check/collect-evidence.py
python -m unittest discover -s tools/pearl-catch-check -p test_evidence.py -v
```

For another stamp, pass `--root`, `--candidate-stamp`, `--baseline-stamp`,
`--executable` and `--baseline-executable`. `--matrix-pattern` defaults to `*`
so interrupted and earlier attempts stay visible. The collector requires both full candidate configurations,
100 unique completed trials each, 12 vanilla baselines, 88 module trials,
successful native checks, detected controls, matching baseline coverage,
unchanged evidence hashes, observer coverage through shutdown, and zero
ordinary console alerts or passive flag events before
`anticheat_criteria_pass` can be true. Every attempt remains in the aggregation.

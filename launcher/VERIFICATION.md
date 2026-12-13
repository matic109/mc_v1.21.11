Built by Olivia — https://discord.gg/TuYdwURgMH

# Runtime loader verification

## Final guard/ownership follow-up — 2026-12-11

`launcher/dist/MatictfLauncher.exe` is rebuilt and tested at 6,243,004 bytes,
SHA-256 `00a5561320f2b6cdeb8126b736b5358699c137c4a0613aa6e9559e416ba963ad`.
Payload build: `d8d0c1fdff5ad2a87e427ff1158ca5240e9a902f210c391f5fcd48d080f01fd7`.
Strict C++ compilation, bootstrap isolation, retransformation, and 119 payload
classes / 38 runtime hook groups pass. Embedded payload and agent resources
match their built JARs, and all compiled production classes match the payload.

The exact EXE attaches successfully to two disposable vanilla games on desktop
session 2, one for each fresh PearlCatch/Paper/Grim matrix. In each game,
duplicate attachment preserves one activation and the same 38 hook groups.
Both 55-trial matrices pass 519 functional assertions but fail the no-flag
criterion: standard counts 35 module-window flag lines; experimental counts
11, with 12 in its later captured excerpts. Both detect the invalid-pitch
positive control and complete all expected sequences. Native results remain
`FAIL`; attachment success does not turn either matrix into a passing result.

The separate full AutoMace suite passes 43 scenarios / 1,793 assertions. The
earlier full PearlCatch suite passes 86 / 1,021; five affected shared-action
regressions pass again with 80 assertions after the AutoMace alignment change.
The older 195-module smoke run below was not repeated for this final EXE.

See [`the completed review`](../build/module-compatibility-review/review.md)
and `build/module-compatibility-review/final-verification.json` for source and
artifact fingerprints, fresh report locations, failed criteria, and limits.

## Earlier desktop verification — 2026-12-10

This file retains the earlier desktop verification. The later AutoMace/PearlCatch
guard and ownership changes have their own evidence in
[`build/module-compatibility-review/review.md`](../build/module-compatibility-review/review.md).
Bridge/bytecode verification is distinct from a new desktop attachment run.

The runtime loader is built for Windows x64, Java 21, and Minecraft Java 1.21.11. Verification covers a disposable vanilla game and a separate production Fabric 0.19.5 game with Fabric API. The Fabric version matches the supplied crash reports. Neither instance installs the client as a startup mod.

## Crash correction

The two real crash reports from 19:02 and 19:03 show `NoClassDefFoundError: dev/mccheat/attach/HookDispatch`: Fabric's Knot loader refused the dynamically appended system-loader agent JAR. The new agent embeds a separate JDK-only bridge, appends that bridge to bootstrap search and verifies identical class resolution from the game and agent before modifying game methods. ASM reads the embedded bridge headers directly when computing stack frames.

`checkRuntimeBridge` creates a real isolated Knot loader, confirms the bridge is unavailable before installation, then verifies shared class identity, stack-frame computation, HEAD/RETURN hooks, inactive callbacks and rollback with an old method body still executing. The bridge depends only on `java.base`. Both this regression check and the payload bytecode check now run during every EXE build.

The module review also corrected X-Ray's mismatched `xRay`/`xray` configuration identifiers and moved Fast Place's cooldown update before vanilla input handling. Its block, crystal and projectile filters are now used by that path.

## Build and bytecode checks

`launcher/build.ps1` builds the Java client, runtime payload, agent, and Windows executable. C++ compiles with C++20, `-Wall -Wextra -Wpedantic -Werror`, and static compiler runtime libraries.

The bytecode check passed for **117 payload classes and 35 runtime hook groups** against the unmodified vanilla game classes. It loads every remapped class through the JVM verifier and preflights every target method. The shipped runtime payload excludes test code and Fabric startup descriptors.

```powershell
.\gradlew.bat --init-script launcher/runtime-check.init.gradle checkRuntimeBytecode
.\gradlew.bat --init-script launcher/runtime-check.init.gradle checkRuntimeBridge
.\launcher\build.ps1
```

## Executable

`launcher/dist/MatictfLauncher.exe`: **6,235,836 bytes**.

SHA-256:

```text
4acd9f0f97e23f309c2cb0cd087046680e9a4f3850504fbc97762a65e624ab36
```

The build identifier covers the client, agent, runtime classes, mappings and pack metadata:

```text
406ee88f2346509d94097e9c1b25f1e47d5b0b0070ba1b138a6fe0012293e32e
```

## Desktop integration

The final executable passed the native/game suite on Windows 11 x64 with Eclipse Temurin Java 21.0.12.1 in both vanilla and Fabric 0.19.5. Vanilla reports are under `build/runtime-check/results`; Fabric reports are under `build/runtime-check/fabric-results`. Both `native-result.txt` and `result.txt` contain `PASS` in each directory; both games exited normally with code 0.

The suite uses the actual executable and game acknowledgement, real Right Shift input, embedded images/fonts, profile round trips for every module switch/setting/keybind, duplicate attachment and incompatible-build rejection. Each of the **65 modules** runs for 12 world ticks with defaults and 6 ticks each at minimum and maximum settings, with disabled ticks between passes to exercise cleanup. A suppressed runtime callback error fails verification.

Behavior assertions inspect actual game results for Reach, X-Ray rendering and filters, Chams glow/color, Timer's float/long return values and movement gate, incoming Velocity packets, Fullbright gamma/effect restoration, Fly abilities, AutoWalk/Scaffold input cleanup, Freecam camera accessors, AutoTool slot restoration, and Fast Place's cooldown/filter settings.

The vanilla check requires the `mods` directory to remain absent. The Fabric check includes Fabric API without installing a startup client mod. `loader-loading.png` captures the rounded reference layout during attachment. `loader-ready.png` records the completed progress line just before the executable closes; `screenshots/injected-menu.png` captures the rendered client menu directly from Minecraft's framebuffer.

The loader uses the reference's 758 × 437 aspect ratio, a 228 × 6 green progress track, charcoal background with curved corner shapes, a centered title and custom minimize/cancel controls. Native checks inspect the rendered progress pixels, client/window dimensions and clipped rounded region. The test minimizes/restores the panel, cancels an actual pending game attachment using the top-right X, verifies that the game remains inactive and responsive, then retries loading successfully. It checks automatic closure after game acknowledgement and a completely filled line. A revoked request permit prevents the game from activating a cancelled request even when its Java helper has already stopped. Cancellation after activation has completed closes the panel without unloading the active client.

The final executable passed these checks in both vanilla and Fabric 0.19.5, followed by all 65 modules' default/minimum/maximum tick/render checks. Supplemental desktop captures at 0.8×, 1× and 1.5× render sizes confirmed rounded clipping, a centered progress track, an accessible X inside the panel, and closing while waiting for a game. These results and screenshots are under `build/runtime-check/ui-scale-results`. This checks resizing; it does not simulate moving between physical monitors with different DPI settings.

Run the complete verification on the logged-in Windows desktop:

```powershell
.\launcher\verify.ps1
.\launcher\verify.ps1 -Mode Fabric -LoaderVersion 0.19.5
```

The verifier writes `native-checks.txt`, `checks.txt`, `native-result.txt`, and `result.txt` under the selected mode's result directory. It uses disposable instances with spaces and Unicode in their paths and does not attach to a personal game session.

## Focused gameplay checks

Both existing Fabric gameplay suites also passed against the current source. These run as ordinary development mods in separate disposable integrated-server worlds, independently of the EXE integration checks above.

AutoMace passed all **24 trials**, measuring server damage, target health, actual attack/swing counts, turn limits, moving targets, profile loading, slot restoration and blocked/disabled cases. `build/auto-mace-check/results/result.txt` contains `PASS`.

PearlCatch passed all **17 seeded trials**, measuring server item use, projectile launch velocities, throw timing and trajectories. The suite also covers offhand arrangements, missing items, cooldowns, mid-sequence cancellation/item loss and view/slot restoration. `build/pearl-catch-check/results-seeded/result.txt` contains `PASS`.

The **2026-12-11 PearlCatch follow-up** expands that suite to **25 passing seeded
trials**. It reproduces and fixes extra vanilla throws from a held use press,
checks release and explicit reactivation, and confirms completion with item
cooldowns removed. See [the focused report](../tools/pearl-catch-check/VERIFICATION.md)
for reproduction details, fresh reports and rebuilt artifact hashes.
The rebuilt executable also passed the complete vanilla integration run,
including the PearlCatch runtime use/release assertions, duplicate attachment
and all 195 module tick/render checks. Both vanilla result files contain `PASS`.

A separate local Grim check subsequently detected the production PearlCatch
module at zero delay with experimental checks enabled (`PacketOrderE`).
The module is not verified as undetectable. See [the anticheat report](../tools/pearl-catch-check/ANTICHEAT.md)
for measured results and limits; the executable was not changed by these tests.

The subsequent attached-runtime follow-up corrected the desktop session timeout
and the separate test agent's retransformation manifest. Duplicate EXE
attachment preserves one activation and the same 37 production hook groups.
The latest standard Grim matrix passed 55 trials; the latest experimental
matrix completed all 55 with correct sequences but recorded one `BadPacketsR`
flag, so experimental compatibility is not a passing claim. The EXE was then
rebuilt successfully with matching embedded payload/agent bytes. See
[the updated verification report](../tools/pearl-catch-check/VERIFICATION.md#attached-runtime-verifier-corrections--2026-12-11)
for retained evidence and the final EXE hash.

## Verification limits

Module smoke checks cover loading, configuration boundaries and tick/render callbacks. The behavior assertions cover the actions named above. They do not establish every gameplay action, item combination or multiplayer environment. Other game versions and modified clients that change the expected methods are outside this verification.

Earlier reports for the Prepare-based Fabric launcher apply to that earlier implementation, not this executable.

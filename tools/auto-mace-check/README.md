# AutoMace in-game check

Run from the project root using Java 21:

```powershell
.\gradlew.bat --offline --init-script tools/auto-mace-check/init.gradle runAutoMaceCheck
```

This opens Minecraft 1.21.11 with a disposable offline profile and superflat
singleplayer world under `build/auto-mace-check/run`. It exercises the production
module through normal client ticks and checks actual integrated-server damage,
target health, hit count, rotation, one main-hand swing per attack, and slot
restoration. Trials include targets outside the initial crosshair, strafing and
vertical motion, slow acquisition,
invalid settings, walls, range/FOV limits and disabled targeting/aim/module states.
The shipped smooth profile is loaded through the production config loader and
saved/reloaded before trials against stationary, strafing, vertically moving and
directly-below targets, plus a six-block drop. Profile trials begin with the
target inside the configured acquisition cone and outside the crosshair.
Every drop measures combined yaw/pitch speed and the turn-speed increase against
the configured limits. A yaw-wrap trial and a direct-response trial cover the rotation boundary and the
unsmoothed controls. These checks verify local behavior; they do not measure
server anticheat detection or predict ban decisions.

Silent trials repeat moving-target and short-drop checks while asserting that
camera yaw/pitch remain under manual control on every tick. Client packet
observations check at most one movement packet per tick and no duplicate
outgoing looks during the drop, after vanilla teleport setup. Server duplicate
look counts are retained separately because setup packets can arrive across the
activation boundary. Server observations verify rotation limits, return
to manual look while stationary, and attacks before
the normal movement update. Attack-receipt alignment and alignment with the
following movement are recorded separately. The attack uses its receipt-time
eye and target box; the following movement uses its own received pose, and its
ray from the original attack eye is retained as a diagnostic. A later look cannot
change the attack-receipt count. Tests also cover manual camera
input, silent yaw wrap, an entire camera revolution, a competing SilentAim module,
and disabling aim/the module during a drop.
Production attacks require the previously emitted look to intersect the bounded
arrival estimate at the attack position. Received geometry independently retains
ordinary reach and visibility; separated poses need not share an impossible ray.
The estimate includes bounded replication cadence, elapsed observation age and RTT.
Aim projects the eye position for the next ordinary
movement, clipping downward projection at the floor. The completed-send observer records the
final movement packet after replacement; missing or stale position/look data
holds the attack until a normal movement packet supplies it. World transitions,
corrections and repeated callbacks cannot reuse a previous action sequence.
No extra movement
packet is inserted to satisfy this guard.
The following look is checked at its own received position. Its intersection
from the earlier attack position is retained as a separate diagnostic; it cannot
amend the attack-receipt result.
The client observer records ordered movement-packet fields during the active
trial. The server matches the decoded fields to that sequence for rotation
limits, including the first active movement, and rejects unmatched movements
inside the active observation.
Setup-inclusive speed/acceleration measurements and duplicate looks remain in
the report, so delayed teleport setup cannot be mistaken for module rotation.
Shield trials spawn a simulated server player with vanilla damage/shield logic
and require the client to receive its raised shield state. The fixture supplies
its loaded state, survival mode, and elapsed shield-use time because it has no
second connected client. They exercise the axe/mace sequence, legacy profiles with the extra
axe hold disabled, initial and follow-up cooldown guards, attack delay, and
target disappearance, plus competing attack hooks. Packet observations reject multiple attacks or a slot
packet after an attack in the same client tick.
The production menu's row builder and card height are exercised in the game:
disabling aim removes all dependent controls from layout and hit testing, and
re-enabling restores them with values preserved through a profile roundtrip.

See [the public anticheat notes](anticheat-notes.md) for dated sources and the
difference between these local checks and server-specific detection claims.
Build checks, artifact digests and test limits are recorded in
[the verification notes](VERIFICATION.md).

To reproduce a specific trial, append e.g.
`'-PautoMaceTrials=profile-strafing-left,profile-strafing-right'` to the command.
Omit this argument for the full suite. A failed alignment includes the final
client-side received positions and rotations in the report.

The client exits after writing `build/auto-mace-check/results/result.txt` and
`checks.txt`. Gradle fails if the client reports a failed assertion or exits
without a passing report. The harness is excluded from the normal mod JAR.
Packet and decision observations use a bounded background writer; a passing
result requires its complete drain.

Built by Olivia — https://discord.gg/TuYdwURgMH

# AutoMace constraints investigated

The starting implementation already contained emitted-pose checks,
projected aim, shared cooldown/delay guards, one attack per client tick,
mandatory axe/mace separation and PearlCatch/SilentAim ownership. Those
protections were retained. The retained 43-scenario / 1,793-assertion
suite and 35/35 attack-receipt intersections are integrated-server
evidence. The earlier Grim reports exercise PearlCatch; no AutoMace
flag is inferred from them.

Two additional constraints motivated narrow production changes:

1. `ClientConnection.send(Packet)` is a request boundary. Packet buffering
   and replacement occur there; overloads and delayed dispatch do not
   have to pass its RETURN hook. Minecraft 1.21.11 bytecode shows
   `sendInternal(Packet, ChannelFutureListener, boolean)` performs the
   actual `Channel.write`/`writeAndFlush`. The pose observer now runs at
   that method's RETURN and covers the final dispatch in channel order.
   This is dispatch evidence, not a server acknowledgement. The attack
   still waits for both position and look, for the same player, matching
   its current position, and adds no movement packet.
2. A position/look correction can keep the same player object and can
   leave a drop, aim, saved hand and pending stun alive across a server
   teleport. Position equality alone does not establish that the old
   sequence still belongs to the corrected drop. The game-thread
   `onPlayerPositionLook` hook suspends that sequence and invalidates its
   dispatched pose, retaining the monotonic attack interval. The
   regression explicitly checks fall/aim/pending/slot/pose clearing and
   interval preservation. Vanilla supplies subsequent movement normally.
   The inspected correction/set-position bytecode does not reset the
   client's `fallDistance`. AutoMace therefore uses only observed descent
   after a correction until landing, even when that field still contains
   eight blocks from an earlier fall. A regression checks this stale-field
   case. Neither player movement nor the vanilla fall field is edited.

The attack ray now originates at the recorded dispatched position,
using the current eye-height offset after the existing equality gate.
It no longer substitutes current position inside that gate's small
numeric tolerance. Target projection remains an aim/guard constraint;
it is not presented as knowledge of an unseen server target position.

These changes address dispatch and lifecycle constraints. They are not
evidence of bypassing any anticheat. Moving-target uncertainty, collision
prediction, cooldown/weapon attributes and reach-edge behavior still
need the recorded real-server trials and must be reported when they
defer, fail or flag. No randomization or humanization delay was added.

`launcher/build.ps1 -OutputName` supports a separate candidate EXE.
The previous tested EXE at `launcher/dist/MatictfLauncher.exe` is preserved
byte for byte (SHA-256
`00a5561320f2b6cdeb8126b736b5358699c137c4a0613aa6e9559e416ba963ad`).
Its additional copy and the original AutoMace/details sources are under
`build/auto-mace-live/starting-point/`. Existing workspace edits and all
previous reports are retained. New regression output parameters avoid
overwriting earlier gameplay results.

The test-only tools record complete settings, outgoing packets, decoded
receipt, actual server pre-attack/damage events and complete logs.
They also isolate an invalid-pitch positive control, distinguish
scripted vanilla baselines from human manual trials, and report flags
in setup/cleanup/boundary windows. Harness launch/file-sharing failures
are retained as incomplete setup attempts, never no-flag passes.

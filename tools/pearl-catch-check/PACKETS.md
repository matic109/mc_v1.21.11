# Observed PearlCatch packet order

Minecraft 1.21.11 / Paper 1.21.11-132 / Grim 2.3.75-2168f82.
The test captures actual outbound Netty writes after the client has chosen
its packets. The observer forwards each packet unchanged. No synthetic
movement or tick-end packet is added to production code.

## Reproduced zero-delay conflict

`build/pearl-anticheat-check/reports/reproduced-experimental/zero-delay-packets.tsv`:

```text
SLOT 0
USE MAIN_HAND, sequence=5, yaw=32, pitch=-90
SWING MAIN_HAND
SLOT 1
USE MAIN_HAND, sequence=6, yaw=32, pitch=-90
SWING MAIN_HAND
TICK_END
SLOT 4
MOVE yaw=32, pitch=20
TICK_END
```

The second slot change follows item use before vanilla ends the tick. The
server recorded `PacketOrderE*`, `rightClicking=true`, in that trial. The
starting module source is retained alongside the trace as
`PearlCatchModule-before.java`; its SHA-256 is
`d20ef79657047137013b8254d3b282a1035751030c2d0c201e1a88a943a809ed`.

## Vanilla and corrected ordering

Vanilla's `ClientPlayerInteractionManager.interactItem` calls
`syncSelectedSlot` before creating the sequenced item-use packet.
`MinecraftClient.tick` processes input before entity/movement updates and
sends `ClientTickEndC2SPacket` near its end. Relevant disassembly is retained
as `vanilla-javap.txt` in the reproduction directory.

The recorded vanilla main-hand baseline sends slot/use/swing, movement when
needed, then tick-end. Its next throw follows a later tick-end boundary.
Movement packets are conditional: a stationary player need not send a move
packet every tick. Tick-end, rather than an invented movement packet, provides
the reliable sequence boundary in this Minecraft version.

The corrected zero-delay trace in
`reports/fixed-experimental-verified/hotbar-delay-0-packets.tsv` follows:

```text
MOVE yaw=32, pitch=-90
TICK_END
SLOT 0
USE MAIN_HAND
SWING MAIN_HAND
TICK_END
SLOT 1
USE MAIN_HAND
SWING MAIN_HAND
TICK_END
SLOT 4
MOVE yaw=32, pitch=20
TICK_END
```

The explicit states are `AIM`, `THROW_PEARL`, `WAIT_CHARGE`, `RESTORE`.
Each real start-of-client-tick invocation advances at most one state/action.
Zero and one both wait one tick between throws; settings 2–6 preserve their
configured tick-end gap. Delay is frozen at activation. Slot and view restore
on the following tick, including cancellation after the charge. The module
continues to consume the original held use until release.

## Offhand baseline difference

Vanilla tries the main hand before the offhand. With a mace selected and a
pearl in the offhand, the captured baseline includes a main-hand use returning
PASS, followed by an offhand use that throws the pearl. That is three outgoing
use attempts for two accepted projectile throws across the baseline sequence.
The module directly chooses the required hand and sends exactly two use
attempts for a successful pair. Baseline packet counts are therefore kept
separate; server item-use statistics must still show exactly one of each.

## Timing interpretation

`wire_tick` counts observed tick-end packets in order. `client_tick` is a
sampled callback counter: it may advance while a queued network write runs.
Packet order, sequence numbers and wire-tick gaps are the asserted evidence.
Integrated-server scheduling may process adjacent client ticks in one server
tick, or separate them by more than one server tick during load. The tests
record those server arrival gaps. Trajectory comparisons require equal
server arrival gaps and fixed projectile-spread seeds; unequal-gap pairs
remain explicitly marked `NOT_COMPARED`.

These observations explain the reproduced conflict and the tested correction.
They do not establish compatibility with other anticheat versions or settings.

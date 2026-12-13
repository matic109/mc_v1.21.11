Built by Olivia — https://discord.gg/TuYdwURgMH

# AutoMace compatibility notes — 2026-12-10

Research uses public source and official server pages. A server receives attack,
movement, rotation, inventory and swing packets; it does not receive the client's
module name. Hiding the camera rotation locally therefore does not hide the
assisted rotation from the server.

## Public evidence

Grim's public `2.0` branch was inspected at commit
[`078259b1302250793d2ebc2520627818eee664b3`](https://github.com/GrimAnticheat/Grim/commit/078259b1302250793d2ebc2520627818eee664b3),
dated 2026-12-09. Its
[Reach check](https://github.com/GrimAnticheat/Grim/blob/078259b1302250793d2ebc2520627818eee664b3/common/src/main/java/ac/grim/grimac/checks/impl/combat/Reach.java)
uses compensated entity boxes, eye positions, look directions and interaction
range. Attacks are queued and checked with movement updates. For 1.21.11 it also
considers attack-range components on the starting and current held items. An
attack using a mace must remain valid for the actual items and range involved;
a hotbar switch is not proof of a valid hit.

Its
[packet-order processor](https://github.com/GrimAnticheat/Grim/blob/078259b1302250793d2ebc2520627818eee664b3/common/src/main/java/ac/grim/grimac/checks/impl/packetorder/PacketOrderProcessor.java)
tracks actions and tick boundaries. The official
[incompatible-mods page](https://github.com/GrimAnticheat/Grim/wiki/Known-incompatible-client-mods),
updated August 17, 2026 when inspected, documents flags caused by non-vanilla
attack order, movement and wall interactions. This supports fixing packet order
and geometry; it does not establish universal thresholds for private aim checks.

The same revision includes
[AimDuplicateLook](https://github.com/GrimAnticheat/Grim/blob/078259b1302250793d2ebc2520627818eee664b3/common/src/main/java/ac/grim/grimac/checks/impl/aim/AimDuplicateLook.java)
for repeated unchanged look updates and
[AimModulo360](https://github.com/GrimAnticheat/Grim/blob/078259b1302250793d2ebc2520627818eee664b3/common/src/main/java/ac/grim/grimac/checks/impl/aim/AimModulo360.java)
for large yaw snaps. Its
[AimProcessor](https://github.com/GrimAnticheat/Grim/blob/078259b1302250793d2ebc2520627818eee664b3/common/src/main/java/ac/grim/grimac/checks/impl/aim/processor/AimProcessor.java)
estimates mouse sensitivity from rotation increments; that processor by itself
does not establish a ban threshold. The
[Post check](https://github.com/GrimAnticheat/Grim/blob/078259b1302250793d2ebc2520627818eee664b3/common/src/main/java/ac/grim/grimac/checks/impl/misc/Post.java)
examines action/movement order and
[PacketOrderB](https://github.com/GrimAnticheat/Grim/blob/078259b1302250793d2ebc2520627818eee664b3/common/src/main/java/ac/grim/grimac/checks/impl/packetorder/PacketOrderB.java)
checks attack/swing pairing. AutoMace delegates look-update suppression and the
last-sent angle cache to vanilla, retains normal swings, and reconciles numeric
yaw gradually when handing control back after an entire camera revolution.

## Named servers

| Server | Verified public information | Unknown from these sources |
| --- | --- | --- |
| PvPHQ | Its [official store](https://store.pvphq.com/) identifies `pvphq.com`. | Current anticheat implementation, thresholds and mace-specific checks. |
| Minemen Club | Its [official home page](https://minemen.club/) lists a modern Mace mode; the [December 7, 2026 Modern Practice announcement](https://minemen.club/news/modern-practice-season-1) describes Mace and Spear Mace practice. Its [rules](https://minemen.club/rules) describe unfair-advantage punishments. | Current modern-mode check code and thresholds; older claims about its classic anticheat do not establish those details. |
| PvP Club / `mcpvp.club` | Its [official privacy policy](https://mcpvp.club/privacy), updated February 17, 2026, explicitly describes gameplay/packet analysis and automatic anticheat bans. | Check implementations, rotation thresholds and current plugin versions. |

The `mcpvp.club` server above is distinct from `mcpvp.com`. No verified evidence
was found that all three named networks run the same anticheat or configuration.
Private checks, reports and staff review cannot be inferred from Grim's source.

## Implementation and validation boundary

AutoMace keeps its existing targeting, fall thresholds, reach, cooldown, motion
lead and axe/mace switching controls. Optional silent rotation uses the same turn
controller as visible aim. The assisted look is applied only inside vanilla's
movement-packet builder and the camera is restored immediately afterwards.
Vanilla retains responsibility for position, on-ground, horizontal-collision
fields and its last-sent rotation cache, including returning to manual look while
stationary or after disabling assistance. There is no
extra look packet before an attack. Each attack still has its normal arm swing.
Rotation increments follow mouse sensitivity and stay within configured combined
speed/acceleration limits. The separate SilentAim module yields during an
AutoMace rotation. Disabling aim exposes only manual crosshair attacks and hides
the dependent controls without deleting their values.

The automated Minecraft 1.21.11 checks run a disposable local integrated server.
They measure actual damage and received packets, including silent camera
behavior, alignment, packet ordering and slot restoration. The local server
does not run Grim or a private anticheat. These checks are evidence of local
functionality and packet invariants, not a verified bypass or a prediction of
ban decisions on PvPHQ, Minemen Club or PvP Club. Public-server tests were not run.
The trials exercise stationary player drops and moving targets; external
movement-prediction checks under directional player input are not tested.

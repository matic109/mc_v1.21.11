Built by Olivia — https://discord.gg/TuYdwURgMH

`auto-mace-smooth.properties` is a loadable profile for the existing Configs page.
Copy it into your game instance's `config/matictf/profiles/` directory. Open the
client menu with Right Shift, select **Configs → auto-mace-smooth**, then enable
**Combat → AutoMace**. Loading a profile turns off other combat modules; save your
current profile first if you want to return to its settings.

AutoMace now uses the target under your crosshair. Aim at the target yourself
throughout the fall and any axe-to-mace sequence. AutoMace does not turn the
camera or change outgoing rotation. Its former Aim Assist, Silent Aim and aim
sliders have been removed; old profiles cannot enable them again.

The legacy profile name remains available. It preserves the fall threshold,
attack delay, cooldown, target filters, mace selection, slot restoration and
optional Stun Slam settings. The profile targets players; turn on Target Mobs
for a local mob test. Normal profile saves retain these controls.

Attacks require reach, visibility and alignment with the previously dispatched
look. Every attack includes one normal main-hand swing. AutoMace does not insert
an additional movement packet. The separate AimAssist and Silent Aim modules
still have their own controls.

Public sources and the limits of server-specific claims are recorded in
[the December 2026 compatibility notes](../tools/auto-mace-check/anticheat-notes.md).

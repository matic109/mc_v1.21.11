# Anticheat flag reference

This folder records checks observed during the local AutoMace-only matrices.

## Latest matrix

| Anticheat | Flagged scenarios / executed | Checks |
| --- | ---: | --- |
| Grim | 1/42; one run incomplete | `TimerLimit` |
| NCP | 6/45 | `MOVING_SURVIVALFLY` |

Latest locations:

- Grim `TimerLimit`: `outside-reach`, target player.
- NCP `MOVING_SURVIVALFLY`: `falling-target`, target player; `correction`, attacker.

## All observed checks

- Grim: `TimerLimit`, `Hitboxes`, `Simulation`.
- NCP: `MOVING_SURVIVALFLY`, `FIGHT_DIRECTION`.

See `flags.json` for the machine-readable record. Raw retained reports are
local build evidence and are not committed with this reference.

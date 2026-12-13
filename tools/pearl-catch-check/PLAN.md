# PearlCatch compatibility work

Scope: Minecraft Java 1.21.11, Java 21, Paper 1.21.11 build 132,
Grim 2.3.75-2168f82 (commit `2168f82c2c97c7ef33c9c428e808ef06a02c6185`).
Keep unrelated working-tree edits. Test only disposable local game instances
and the existing loopback server; leave Grim check implementations and
punishment settings intact.

1. Preserve the starting module source and reports. Reproduce zero-delay
   `PacketOrderE` with experimental checks enabled, vanilla input as a separate
   baseline, and the existing invalid-pitch positive control.
2. Observe actual outgoing slot-change, item-use, swing, movement and tick-end
   writes. Preserve order and use sequence numbers. Compare vanilla main-hand
   and offhand throws, and inspect the pinned vanilla bytecode.
3. Use explicit aim/pearl/wait/restore states. Normalize zero to the next client
   tick and freeze delay per activation. Keep one-shot shutdown, held-input
   consumption, cooldown checks, offhand selection and owner/world cleanup.
4. Expand the integrated-server regression matrix to delays 0–6, both offhand
   arrangements, held input and early/late cancellation. Measure server item
   statistics, projectile launches, view/slot restoration, reactivation and
   seeded trajectories under the new scheduling contract.
5. Run the TCP matrix independently with standard and experimental checks.
   Count every flag in measured windows, separate vanilla baselines and positive
   controls, retain full preparation logs, and assert exact outgoing use counts
   and tick-end boundaries. Exercise three actual reconnect timings.
6. After the source passes in game, rebuild the launcher, launch vanilla with
   no startup client mod and attach that EXE twice. Run the same Paper/Grim
   checks through the attached production code, verifying one activation and
   no inherited sequence after reconnect.
7. Compare complete PE resource bytes against the built runtime/agent JARs,
   compare every payload class against compilation output, record source and
   executable hashes, and publish observed results and remaining limits.

A successful uninterrupted activation must produce exactly one server pearl
use and one server wind-charge use, then restore the slot and view. Explicit
cancellation and unavailable/cooling-down items have separately declared 0/0
or 1/0 expectations. Unexpected missing or additional uses fail compatibility.
Positive-control flags are expected evidence that Grim is active. A no-flags
result applies only to these named versions, configurations and scenarios.

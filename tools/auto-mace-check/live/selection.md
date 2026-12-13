Built by Olivia — https://discord.gg/TuYdwURgMH

# Selection evidence — 2026-12-11

The target pair is Minecraft Java 1.21.11 and Paper 1.21.11 build 132 on
Temurin Java 21.0.12.1. Every game connection is loopback. The public
endpoints below are used only for documentation and official downloads.

GrimAC is the primary selection. Its official README recommends Modrinth
for current builds and supports Paper and Java 17+. The official Modrinth
record explicitly lists **1.21.11**, **paper**, and the exact distribution
**2.3.75-2168f82**, published **2026-12-11T06:44:56Z**. This is an official
alpha build, not a stable release. Its reach, hitbox, movement simulation,
cooldown/item state and packet order checks are relevant. The unchanged
production configuration retains default thresholds, cancellation and
setbacks; verbose console reporting is enabled for observation.

- https://github.com/GrimAnticheat/Grim/blob/2.0/README.md
- https://api.modrinth.com/v2/version/U78MQ1Y4
- https://github.com/GrimAnticheat/Grim/commit/2168f82c2c97c7ef33c9c428e808ef06a02c6185
- https://github.com/GrimAnticheat/Grim/blob/2168f82c2c97c7ef33c9c428e808ef06a02c6185/common/src/main/resources/config/en.yml

Updated-NoCheatPlus is the second independent candidate. Its official
repository points to the CodeMC distribution. Build **294**, commit
**9b294840328a9aa569fe53b7c23cbfe8802ee410**, completed successfully on
2026-12-09, with 85 CI tests and no CI failures. That source includes
`V_1_21_11(774)` and the January 2026 compatibility work. Its independent
fight direction, reach, visibility, no-swing, attack-frequency and movement
checks provide relevant coverage. It is a development build. Runtime
startup, enabled checks and the isolated positive control must succeed
before its results can count as anticheat evidence.

The official README requires compatible ProtocolLib for full fight/net
coverage. ProtocolLib's official development release notes explicitly
include `1257506` (1.21.11 support) and `774e679` (1.21.11 supported).
The pinned Spigot distribution has the GitHub-published SHA-256
`66dfd1a5a6be39f13a36318953e647dcf45d5baaf04c9e8b9c4d8fdcc039aab3`.
The newer Paper-only artifact advertises API 26.3, so it was not selected
for Paper 1.21.11. No changes to anticheat code or checks are made.

- https://github.com/Updated-NoCheatPlus/NoCheatPlus
- https://ci.codemc.io/job/Updated-NoCheatPlus/job/Updated-NoCheatPlus/294/api/json
- https://github.com/Updated-NoCheatPlus/NoCheatPlus/blob/9b294840328a9aa569fe53b7c23cbfe8802ee410/NCPCore/src/main/java/fr/neatmonster/nocheatplus/compat/versions/ClientVersion.java
- https://github.com/Updated-NoCheatPlus/NoCheatPlus/commit/959f8151ab4939fdb4447904720c84a97847e8b0
- https://github.com/dmulloy2/ProtocolLib/releases/tag/dev-build
- https://github.com/Updated-NoCheatPlus/NoCheatPlus/blob/9b294840328a9aa569fe53b7c23cbfe8802ee410/NCPCore/src/main/java/fr/neatmonster/nocheatplus/config/DefaultConfig.java

Vulcan was researched but not selected: it requires an official paid
license, and none was supplied. No unofficial copies or public test
servers are used. NCP is not counted as successful merely because a JAR
was obtained.

- https://vulcanac.net/wiki/usage/first/

Downloaded artifact URLs, sizes and SHA-256 digests are recorded in
`build/auto-mace-live/artifacts.json`; Grim's official SHA-512 and the
ProtocolLib GitHub digest are verified before installation.

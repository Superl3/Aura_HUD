# R2 remediation — START HERE

Status: **HOLD S7 FINAL CANDIDATE / remediation not yet implemented**
Independent audit: [complete original report](docs/reviews/R2-INDEPENDENT-AUDIT.md).
Audited frozen SHA: 48545bd026fcb2dd3bca999769461f9d566d4fa0
Original audit SHA256: b7967e6302e01a26ad132c0d53066ac0a85488ba224dca6a38f98d2fdf866bd7
Original bytes retained; this intake is not a rewritten audit.
R2 snapshot CI 47521259382 SUCCESS on exact audited SHA. It establishes a build baseline, not the absence of defects.

## Objective

Retain the single Native XR session, MediaGrantLedger, actual shared camera/PCM producer, mic arbiter, authenticated companion and separate local/external approval design. Fix failures at real Android, media, AI and network boundaries. Do not expand product scope, repeat unrelated historical implementations or promote unverified device features.

Use this branch at the exact intake commit supplied by the coordinator as the common remediation base. It is the frozen audited product code plus the independent report and work instructions, not an S7 APK. Do not modify review/r2-audit-20261205 or main. Do not read/merge the historical module PRs independently. Every finding must have a disposition, code/evidence and owner.

## Work allocation (four independent repair lanes, one existing N lane)

| Lane | Scope / branch | Exclusive code ownership | Primary issues |
|---|---|---|---|
| RM — M3 | fix/r2-composition | app except PuckRealtimePorts.kt and M3RealtimeSession.kt; shared Gradle/Manifest/CI; integration tools and tests | 001,005,018,020 UI policy,031,032 composition |
| RP — P | fix/r2-media | hardware media (SharedMediaEngine, MediaEngineTypes, Mp4Capture, CameraPipeline, PcmAudio, related tests); not gesture/tracking | 004,006,011,013,014 engine,028,029,032 media; 003 producer |
| RI — I/G | fix/r2-realtime | feature-assistant, gateway, app PuckRealtimePorts.kt/M3RealtimeSession.kt and their own tests; tools/audit/s7 replay | 002,003 consumer,007,012,015,016,021,022,023,024,032 protocol |
| RX — X/U | fix/r2-xr-resilience | hud-renderer, hardware tracking/gesture files and related tests; no app | 008,009,019,020 renderer,030,032 native |
| N — existing | feature/n-unified-connectivity | wireless-bridge, companion-transport, phone-companion, N-specific app screens (and N-owned config until final merge) | 010,017,025,026,027,032 loopback |

The lane branches are proposals, not automatically created. Each uses an independent checkout. N already exists; continue on its own branch, do not create a second competing N implementation. RM owns final composition and integration. RP/RM and RP/RI agree interface deltas before altering shared APIs; publish small contract changes with exact SHA if needed. Avoid changing core-contract or app ownership from other lanes. Each lane may use Fake ports to test until integration. Do not overwrite another lane's file.

[All 32 dispositions and acceptance criteria](docs/audit/R2-REMEDIATION-MATRIX.md) are authoritative for tracking. [Detailed implementation handoff](docs/audit/R2-REMEDIATION-GATES.md) defines tests and merge order. Use the original report for evidence and suggested fixes; suggestions are hypotheses/design inputs, not mandates to implement unsafe shortcuts.

## N moving branch

At intake, remote N12 = 54e533d1e4ccc44a1e6d9c601b03c848a3036de8.
N11 = 1787c8113c04e36b8a3c4b6993c200525546f039; push/PR CI 47521131580 / 47521136793 SUCCESS. N11 one physical short group-restart trial recovered READY/AUH3 without Puck input; second observation expired, not a second PASS. N12 authenticated Bluetooth readiness is a new path with pending device tests and then-running CI 47523566472 / 47523570595. Local N12 full tests failed in existing Windows loopback tests; new HMAC tests passed. Verify latest exact N handoff before assigning duplicates. R2-027 may overlap N11 GroupShutdown; do not mark resolved until source and regression prove it. N12 is not part of the audited snapshot and has not been merged into this intake. Audit N10->accepted N delta separately.

## Output and gate

For each lane: one coherent final commit/PR against the common intake, issue-by-issue disposition (FIXED_CODE, RISK_MITIGATED, DEVICE_PENDING, REPRODUCED, REJECTED_WITH_EVIDENCE, or DEFERRED_WITH_APPROVAL), test commands and logs, exact SHA and remote CI. Do not count old CI or fake tests as hardware acceptance. No secrets, raw private media or credentials in Git.

Final RM: merge accepted lanes once, merge accepted N once; resolve semantic interactions and re-review actual production paths. Run all modules, Native C++ and gateway burst tests; clean HEV build/package and repeated Linux socket regressions. Produce one pinned corrected candidate and handoff. S7 final candidate remains HOLD until mandatory code gates are met, CI confirmed and independent targeted re-review completed. S7 device scenarios then establish remaining physical facts. No main merge or production release.

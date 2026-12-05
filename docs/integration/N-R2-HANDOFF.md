# N ? R2 remediation handoff

## Scope and baseline

- R2 reference: `9b661c1af4724b587b8216f6630a48459bfb2f81` (integration/r2-remediation).
- Read REMEDIATION.md, docs/reviews/R2-INDEPENDENT-AUDIT.md, docs/audit/R2-REMEDIATION-MATRIX.md and docs/audit/R2-REMEDIATION-GATES.md at that exact reference. Original audit SHA-256: b7967e6302e01a26ad132c0d53066ac0a85488ba224dca6a38f98d2fdf866bd7.
- Existing N12 parent: `54e533d1e4ccc44a1e6d9c601b03c848a3036de8`; shared N10 ancestor: `47a2c1e263282188f7b5fb31932700cfc8e87d6f`. N11: `1787c8113c04e36b8a3c4b6993c200525546f039`.
- Keep the existing N branch and PR #23. No broad merge of RM/other repairs; review the N10-to-accepted-N delta during RM integration. No audit branch, main, other lane worktree or device operations.
- N11 serialized group shutdown and N12 authenticated Bluetooth readiness are preserved; their prior device evidence (including the 61-second outage recovery) is historical, not device acceptance of this revision.

## Disposition and regression coverage

| Finding | Disposition | Production repair and regression |
|---|---|---|
| R2-010 | Fixed in code; device pending | Reserve separate bounded pre-auth/health capacity from 64 TCP/UDP data permits. Real authenticated probe succeeds at 64 idle CONNECTs; wrong token and 65th data session rejected, revocation releases sockets. Both half-close directions have a 30 s absolute grace (200 ms injected in regression); 3 consecutive health failures required, short 2/4 s retries, genuine network identity loss/revoke still stops immediately. RelayCapacityRegressionTest exercises actual SOCKS sockets and probe; existing SOCKS TCP/UDP tests retained. |
| R2-017 | Fixed in code; paired-device compatibility pending | Constant-space monotonic one-shot IDs per authenticated mailbox and group high-water marks replace both 1024 caps. Replayed/denied group cannot be revived by later frame ID; active lane checks and consent remain. Queue expiry uses monotonic clock (auxiliary 20 s, text/end 2 min) and checked before write; receiver never executes a previously consumed sequence. R2LifetimeRegressionTest covers 1100 mixed frames, 1100 group IDs, expiry, old replay and invalid namespace. AUH4 explicit gate prevents silent AUH3 mismatch. |
| R2-025 | Fixed in code; device pending | Remove dead VPN manual/specifier branch. Observe exact provisioned private SSID and on-link peer address; classify location/SSID unavailable, missing or wrong network, host/peer change, ambiguity, observation unavailable. Same exact identity checks used for UI and service before start/health. No automatic network selection, no app-only VPN enablement. VpnWifiStateTest covers decision classification; Android callback and OEM identity behavior remain device tests. |
| R2-026 | Mitigated in production; device pending | Bounded pre-auth pool (4 total, 1 per source, absolute 8 s), single authenticated winner, listener epoch invalidation and socket cancellation. Pinned TLS, AH1 secret, offer checks and one active session remain. PreAuthPoolRegressionTest uses real JDK TLS/pinned authentication while a different source holds a slow socket; rejects duplicate source; tests actual timeout/cancel. Not a claim of immunity to a multi-source flood. |
| R2-027 | N11 repair retained; residual race fixed in code; device pending | Unknown create completion no longer launches overlapping requests. Stop tracks pending create and epoch, waits for exact owned group; absence before completion is not proof. A single outstanding removal has separate callback epoch, then verifies absence; timeout stays unconfirmed. GroupShutdownTest covers late create, unknown completion, foreign group, removal pending/ack and stale callbacks. Android removeGroup has no group-ID argument; real platform callback ordering still requires S7. |
| R2-032 | N portion: local tests passed; independent Linux gate added | Eight mandatory Linux repetitions of existing and new actual TCP/UDP/SOCKS regressions; no retry-until-pass. Every round records log, exit, XML counts and fails if missing/failed/skipped. RM retains integrated CI/re-audit ownership. |

## Reproduction and host verification

Isolated archive of N12 source (not a modified existing worktree): actual production code plus regression fixtures. The compatible first method of R2LifetimeRegressionTest fails at zero-based frame 1026; the original relay with 64 concurrent data connections rejects the health handshake with EOF. Baseline health fixture is retained at wireless-bridge/tools/r2-baseline/R2BaselineHealthTest.java (not in production test set). Baseline command: `:companion-transport:testDebugUnitTest --tests '*R2LifetimeRegressionTest' :wireless-bridge:testDebugUnitTest --tests '*R2BaselineHealthTest' --continue`.

Final local command: `gradle --offline --no-daemon --max-workers=2 --continue testDebugUnitTest :app:assembleDebug :phone-companion:assembleDebug` using Gradle 9.6.0/JDK17 and SDK36 on Windows. Build3 succeeded; XML: 299 tests, zero failures/errors/skips, 53 suites; both APK assembly tasks succeeded. New/extended suites: R2Lifetime 4, PreAuthPool 2, RelayCapacity 3, VpnWifiState 1, GroupShutdown 6. Build1 had an incorrect EOF-only test expectation for TLS fatal alert (fixed to require bounded drain then closure) and existing Windows SOCKS UDP roundtrip authentication reset. Build2 overlapped the last source/test edit and hit compilation mismatch; build3 ran after those edits. Earlier failures retained in local evidence. Do not infer Windows socket failure cause solely from successful rerun. Linux repetition gate explicitly independent.

## Compatibility / ownership decisions

AUH4 is an explicit paired protocol upgrade for ordered one-shot IDs. Existing AH1 identity, PB3 saved profile, authentication, consent, epoch and independent auxiliary nonce remain; AUH3 is rejected before credentials. Update both APKs together with a compatible signer in S7, not on existing devices in this task. Version 14 / 0.4.12-n-r2 candidate names distinguish the code. Native OpenXR and media implementation unchanged. N-specific CI workflow does not modify shared RM CI.

## Remaining acceptance

- Exact final integrated candidate: paired AUH4 install/migration, mixed AUH3/AUH4 fail-closed; original saved identity, no unsolicited consent or lane replay; long real operations across reconnect.
- Actual Puck HEV/VPN under long workload, status probe during saturation, genuine uplink loss/revocation and transient recovery; verify Android location-off and redacted SSID diagnostics.
- Actual TLS handshake concurrency and device/network churn.
- Delayed create/removal callbacks and unrelated-group preservation on Android; confirm cleanup, never count unconfirmed timeout as verified; retest N11/N12 short/long outages.
- RM integrated compile/test/CI, independent targeted re-audit, S7 device acceptance. No claim of full R2 release acceptance.
- Exact source SHA and observed remote run outcomes are recorded separately in the results ledger / PR after verification.

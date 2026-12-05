# RN R3 results ledger

## Identity and scope

- Intake: `0678cd3451cc640baf9a85e35a89f8745c8b534c`.
- Tested production delta: `2d4eeedc377c4d14cfa77055ea08c8d0874480cf` (direct child of intake).
- Branch: `fix/r3-network`. [PR #32](https://github.com/Superl3/Aura_HUD/pull/32) targets `integration/r3-remediation`; no merge performed.
- Detailed production changes and local reproduction: [RN-R3-HANDOFF.md](RN-R3-HANDOFF.md).
- This ledger is a documentation-only follow-up to the tested SHA, not another production change.
- R3 audit original unchanged. No changes to other worktrees, shared Gradle verification/locks, signing, device, audit refs or main; no old branch merges or provider calls.

## Disposition

All six entries use the tested source SHA above. Host verification does not establish device acceptance.

| ID | Disposition | Evidence / outstanding S7 gate |
|---|---|---|
| R3-01 P1 | FIXED / HOST_VERIFIED / LINUX_REPEAT_PASS | Intake actual relay red: 8/32 greetings admitted, 24 rejected. Fixed actual sockets: 32 pending greetings + authenticated health probe + 32 CONNECT success; 73rd pre-auth refused; permit reclamation; 10 s absolute deadline under slow trickle. Existing 64-data saturation and revocation tests retained. S7: HEV DNS/web bursts, sustained throughput/latency, resource usage and real relay loss/revoke. |
| R3-06 | FIXED / HOST_POLICY_VERIFIED | Bound Wi-Fi identity policy rejects positive contradiction but does not tear down on unrelated callbacks or metadata redaction. Initial positive identity gate unchanged. S7: Android location/SSID redaction and actual network/peer/relay loss. |
| R3-12 | FIXED / HOST_SOCKET_VERIFIED / LINUX_REPEAT_PASS | UDP echo remains alive after association close, independent echo still works, closed association cannot forward, data permit reclaimed. S7: actual Puck UDP cleanup. |
| R3-16 | FIXED / HOST_TLS_VERIFIED | Explicit incompatible magic rejection before secret approval; pinned client detects new rejection marker, legacy EOF remains unconfirmed auth, no AUH3 downgrade. Actual TLS and wire tests. S7: AUH4 pairing, mixed-version peers and diagnostics on both devices. |
| R3-20 | FIXED / HOST_POLICY_VERIFIED | Bluetooth availability failures use the existing exact saved-network recovery path; rejected proof still fails closed, authenticated WAITING does not fall back. Existing 180 s beacon deadline preserved; scan window capped at 90 s. S7: Bluetooth off, bond removed, permission denied, missing listener and actual Android network request/reconnect. |
| R3-23 | FIXED / COMPILE_VERIFIED | Recovery configuration is read from actual persisted profile-bound state on refresh rather than a duplicate mutable UI flag. S7: real keystore/process recreation, provisioning, save/reset and screen display. No fake persistence test substituted for this gate. |

## Local results

- Red run on actual baseline relay, corrected count diagnostic: 8 of 32 legitimate greetings admitted; rejected=24.
- First full local task graph: 364 tests, 1 failure in existing `SocksRelayTest.authenticationAndTcp` (auth read timeout); retained logs/XML, not waived and cause not conclusively assigned to host.
- Final incremental full task graph: `gradle --offline --no-daemon --max-workers=2 --continue testDebugUnitTest :phone-companion:assembleDebug` on Windows, JDK17, SDK36, Gradle9.6.0, strict verification retained. BUILD SUCCESSFUL; XML 365 tests, 0 failures, 0 errors, 0 skips. Module counts: app 48, companion-transport 38, core-contract 18, feature-assistant 42, feature-utility 31, hardware 78, hud-renderer 38, phone-companion 1, system-control 21, wireless-bridge 50. Unchanged modules reused up-to-date results.
- Phone debug APK: 7,736,955 bytes, SHA256 `ccc2ee0fa7948517a6104fce4bd495d103c8e0146315e662ffe11aff28b06eae`. Local Puck packaging not attempted because Linux HEV build/provenance requirement was preserved; app compilation and unit tests passed. No install or signing migration.
- Local raw evidence: `D:/AuraHUD-RN-20261206-evidence` (baseline red logs/XML, green1 and green2 logs/XML, authenticated CI failure logs, downloaded round summaries and XML).

## Remote CI

| Run | Source / result | Verified detail |
|---|---|---|
| [Intake push 47538456375](https://github.com/Superl3/Aura_HUD/actions/runs/47538456375) | Intake / FAILURE | Strict verification failure for `com.google.guava:guava-parent:33.4.8-jre` POM. Pre-existing shared dependency verification blocker. |
| [RN push 47540558213](https://github.com/Superl3/Aura_HUD/actions/runs/47540558213) | Exact tested SHA / FAILURE | Native host regression step blocked before tests by Maven Central HTTP 429 for `org.bouncycastle:bc-jdk18on-bom:1.80.2` POM. No green full push claimed. |
| [RN PR 47540592289](https://github.com/Superl3/Aura_HUD/actions/runs/47540592289) | PR merge checkout `b9063ce6f4e956e7d10a58e434ed282f4434645e` / FAILURE | Native TrackingSampler, UTF-8, synthetic Gateway, HEV gate/build, and all eight Linux repetition rounds passed. Full Gradle build/test failed strict verification of the same guava-parent POM in `:app:mergeDebugUnitTestManifest` and `:core-contract:testDebugUnitTest`. |
| [RN exact-source Linux repetition 47540784864](https://github.com/Superl3/Aura_HUD/actions/runs/47540784864) | Exact tested SHA / SUCCESS | Existing N-only workflow manually dispatched after push failed before reaching repeat gate; not a full CI rerun. All 8 rounds, 13 tests / 5 suites each, exit 0 and XML PASS. |

Downloaded and parsed both sets of per-round artifacts, checking embedded source SHA:

- PR integration repeat artifact ID 15941576790, `integrated-r2-loopbacks-b9063ce6f4e956e7d10a58e434ed282f4434645e`: 8/8 rounds, 104 tests, 0 failures/errors/skips.
- Exact RN repeat artifact ID 15941333465, `n-r2-loopbacks-2d4eeedc377c4d14cfa77055ea08c8d0874480cf`: 8/8 rounds, 104 tests, 0 failures/errors/skips.
- Combined repetition observations: 208 test executions; not 208 distinct tests and not a substitute for full CI. No failed product test was hidden by a retry.

## Handoff and limitations

- RN status: HOST_VERIFIED / LINUX_REPEAT_PASS / INTEGRATION_HOLD. Full remote green and S7 acceptance remain unverified. RM owns trusted dependency verification metadata and integrated full CI; no pin bypass in RN. Maven Central throttling is a separate observed failure from strict verification.
- Implementation decisions: 72 pre-auth admission slots and 273 worker cap with 64 data slots preserved; explicit incompatible-version reject marker without changing AUH4 success or enabling downgrade; existing exact saved WPA2 recovery reused only for availability failures and inside existing recovery deadline. Old peers that silently close cannot establish a definitive protocol mismatch. Physical resource behavior and Android callback/keystore behavior remain S7 gates.
- RM should integrate this production delta once, preserving all R2 corrections; correct trusted shared pin issue and verify a clean full CI. Do not accept a device or merge main on the basis of this ledger.

# R3 remediation — single intake, S7 HOLD

Reviewed snapshot: f626eaaa3a56592b9221f1d5ba019ce3ad7a6eec (integration/r2-integrated-review).
Independent report: [R3-INDEPENDENT-REVIEW.md](docs/reviews/R3-INDEPENDENT-REVIEW.md).
Exact uploaded original: 79,386 bytes, SHA256 a747c472fd430ae2f5dbd70712a9b2d9651be673bb290d4350093478b8a18aa9. Preserve its bytes; do not edit it.
Read the [R2 integrated handoff](docs/audit/R2-INTEGRATION-HANDOFF.md) only for cross-boundary history. This branch contains the complete five-lane product. No need to merge historical PRs or reimplement closed R2 issues.

## Release decision and verified CI root cause

R3 independently found no proven P0 remaining in the source. S7 still HOLD. No real provider or device acceptance inferred. Exact reviewed CI push 47532678717 and PR 47532684272 failed in the full Gradle test/build step on two Maven Central verification metadata entries: kotlinx-coroutines-bom-1.8.0.pom and guava-parent-33.3.1-android.pom. Eight-round Linux bridge and prior HEV steps passed. Earlier 69f4f5f push 47532500139 failed on HTTP 429 (different cause). Do not attribute the full failures to codec, Windows socket behavior or compilation without evidence.

RM adds exact SHA256 pins from canonical HTTPS Maven Central with repository SHA1 sidecar checks, retains strict verification and locks. This is consistency verification, not independent publisher-signature attestation. Current R3 clean CI has to prove the fix; more missing metadata or rate limits may appear. Do not suppress verification, ignore tests or retry product test failures until pass.

## Focused correction lanes

Use the exact common intake SHA provided by the coordinator, separate worktrees, PRs to integration/r3-remediation. These are follow-up repair assignments, not a new architecture or a reason to reopen all the old PRs. No main or frozen R2/R3 review tree changes.

| Lane / branch | Scope | Mandatory / focused |
|---|---|---|
| RN / fix/r3-network | wireless-bridge, companion-transport, phone-companion, N-specific app screens; coordinate app UI changes with RM | R3-01 P1; R3-06/12/16/20, N screen state R3-23 |
| RP3 / fix/r3-media | hardware media engine, codec/recorder/recovery/clock and tests | R3-02 P1; R3-03 diagnostic code; R3-07/08/11/19/22 |
| RI3 / fix/r3-realtime | feature-assistant and gateway, PuckRealtimePorts/M3RealtimeSession, corresponding tests | R3-09/10a/b/c/18/24; preserve R2-002/005 fixes |
| RX3 / fix/r3-xr | renderer/native and hardware tracking/gesture, tests | R3-13/15; real presentation eligibility contract for RM; R3-14 infra coordinated with RM |
| RM / current intake and final integration | app composition, shared CI/build, evidence, S7 coordination | CI root cause, R3-04/05/14/15/17/19/21/25; integrate exact lane heads |

Do not wait on hardware for code repair. Reproduce actual path and test boundary, record exact SHA, outcomes and unverified assumptions. Keep existing consent/epoch, native single XR session, separate local/external approvals, no duplicate camera/mic ownership. No real provider calls or keys, device/ADB/permission/installation changes, destructive signing migration, or main merge.

## Mandatory P1 gates

R3-01 (RN): bounded SOCKS pre-auth capacity at least DATA_LIMIT plus health headroom, no 9th legitimate handshake immediate reset, preserve absolute handshake deadline/constant-time auth, distinct bounded data admission and authenticated probe. A real relay test holds/bursts 32 concurrent valid CONNECT handshakes and a parallel probe; all legitimate requests accepted with expected data cap, wrong credentials and excess data still rejected. Repeat Linux gate eight times with no masking. Do not just increase an unlimited worker pool; verify bounded concurrency and cleanup. R3-06: once positively bound, distinguish redacted metadata from actual identity contradiction; never silently bypass VPN consent, network loss, TLS checks or explicit user stop. R3-12: keep UDP echo alive through close test and assert data permit release. R3-16/20/23: honest mismatch/recovery status, no AUH3 fallback or unapproved network fallback.

R3-02 (RP3): retain previously accepted recorded media even when camera or mic closure is unconfirmed. Muxer writer ownership must be independently confirmed before bounded drain/no EOS and stop; no concurrent writers. Validate the real file before publishing the matching finalized MP4 with CLEANUP_UNCONFIRMED plus original capture/finalization issue. Keep uncertain camera/codec/mic ownership quarantined; never reopen until genuinely released. If safe stop/validation cannot be proved, retain private recoverable artifact and explicit failure, not a destructive 24h deletion. Exercise actual finalize boundary for both camera and mic close-unconfirmed paths, not just a disconnected pure decision. No automatic recovered file export. R3-07/08/22: bounded queue/time correction with actual stalled worker and late read return cleanup; no fabricated PCM, no reset across approval epoch. R3-11: safe bounded scan/retention and visible management policy; do not delete private data without approved policy. R3-19: truthful policy stop reason and FGS status with RM.

R3-03 (RP3/S7): do not loosen the new save validator merely to pass a test. Build exact standalone R2MediaInstrumentation APK, retain manifest, package/runner, signer/hash. It uses synthetic GL/PCM only, real AVC/AAC codecs, muxer/extractor and full decode of salvaged/retained files. Run in a separately approved queued S7 device interval after confirming target package identity and no active competing capture; no production APK replacement, no real media/provider. Check runner exit/result, real Android tail/sample span, cleanup. If fails, analyze actual evidence and repair validation; never publish unvalidated partial as complete. Synthetic diagnostic may be scheduled independently of final production signer (not S7 capture acceptance); do not count APK assembly as device execution.

R3-04 (RM/operator): distinct package/version/profile evidence. Retain applicationId and single process: default code 16, natural trial 17, S6 gesture 18, probe 19; Phone code 16. No side-by-side install; next distributable default must exceed highest distributed trial code. No downgrade, uninstall/data clear, or signature bypass. SHA-pin current top-level Actions (not an action-major upgrade), exact dependency verification; HEV is explicit Linux prerequisite: `python3 tools/ci/hev_provenance.py build` before Puck assembly, and `verify`/package verification fails closed if missing/stale. Do not make ordinary Gradle configuration implicitly clone/download native sources; CI builds pinned sources then verifies inputs/outputs. Stable S7 signer remains operator-provisioned using existing build.gradle.kts environment interface; independently compare public cert fingerprints to installed/previous compatible APKs. CI ephemeral APKs not installation candidate. Do not commit keystore or read secrets.

## P2 handling and cross-lane checks

- R3-05 RM fixes literal question marks via UTF-8 roundtrip and scan; assert actual Hangul.
- R3-06/07/08/10c/22 address transient errors rather than repeatedly killing a normal session. For RI focus duck/loss distinguish local interruption and revocation; stop/truncate actual played head, no invented time; retain grant gate. Never continue sending after revoke. Test real controller + production playback adapter, required/visual byte budgets, cancel ordering and slow relay (R3-09/10/24). No automatic paid retries. R3-18 precise diagnostics.
- R3-13 optional tracking transient failure recovery, bounded rearm on fresh session cycle, latest raster must never display hidden/stale content. R3-15 is privacy-relevant: no sensitive tool approval if XR session not running or exact preview never actually submitted/visible. RX exposes honest presentation eligibility; RM gates approval before arming and before dispatch, invalidates on visibility loss, no fallback to a blind F2. Treat this as mandatory before sensitive tools accepted, even if the auditor rated P2. R3-14 CI invokes actual Gradle nativeHostTest with pinned headers rather than silent skip.
- R3-17 show salvaged versus failed recording consistently without hiding the original error; R3-19 policy stop reason; R3-25 explicit audio-release denial feedback without relaxing gate.
- R3-21 CI budget 45 minutes, actual durations recorded. P2 scope remaining must have disposition, not necessarily all code changes before short S7 if safe and explicitly deferred. Do not increase features.

## Final acceptance

1. Exact new source CI passes clean full module suite, eight Linux repetitions, native Debug+Release actual TrackingSampler, gateway 12+ synthetic, HEV provenance/build/package, both APKs and natural profile badging, standalone diagnostic artifact. A Windows flaky test is not waived. Preserve full and repeated XML separately. CI may not use signing secrets.
2. RN/RP3 P1 source corrections and regressions; RM integrates exactly once and resolves actual interfaces; targeted independent delta review rather than another broad audit. Keep f626eaa immutable; all new changes in new branch. No claims that P0 cannot recur on device.
3. Operator provisions compatible stable signer and public certificate fingerprints. R3-03 approved standalone diagnostic executes and passes before real recording. Confirm no device-session collision using dedicated Shubi ADB queue and scenario lease. No device operations in repair lanes.
4. S7 short FGS/consent/revoke/salvage/real AI audio and network, then 5min A/V, up to 30min combined, wearer/UX. Actual provider call only with separately approved operator model/account/cost. No 80min test under current cap. R3 report section 5 remains authoritative. Physical/provider evidence exact SHA/profile/signer/APK, not mock or test count.
5. HOLD S7 production candidate and main until gates pass. Record all R3 IDs, source fixes, device-only residuals and risks in integrated handoff.

## RM intake host evidence

- Windows JDK17 / SDK36 / Gradle9.6.0 strict offline :app:testDebugUnitTest :hardware:assembleDebugAndroidTest :phone-companion:assembleDebug: final BUILD SUCCESSFUL; app 48/48, no failures/errors/skips. Initial attempted Korean replacement omitted Kotlin string quotes; compiler correctly rejected it, corrected before final run.
- Actual standalone diagnostic package and instrumentation target both io.github.superl3.aurahud.hardware.test; runner io.github.superl3.aurahud.hardware.R2MediaInstrumentation, API34/target36. Local APK 46,518,010 bytes, SHA256 b1ee224bfd18633ed0e1ff5cf41be6c86334ccd23fdfab8aec482ab98eca35a5. Not executed on device; CI now builds and retains diagnostic APK, manifest and hash/cert/source metadata.
- UTF-8 scan and exact restored disclosure PASS; profile identity gate positive and negative synthetic inputs PASS. Actual APK profile check requires Linux CI. No Puck package built locally; no full suite rerun in this intake; prior exact review has full host and Linux repeat evidence but full CI red.
- New metadata pins checked against canonical Maven Central: kotlinx-coroutines-bom-1.8.0.pom SHA256 1239e9dbe1397cd5971342956b2511bc3ace7b641842e4372a088dcfa8b9ad55; guava-parent-33.3.1-android.pom SHA256 6e11986ea7250b51f847157e2dc937f32a306804dfce0007a5e81ddb9b95c579. Both SHA1 sidecars matched. CI still required.

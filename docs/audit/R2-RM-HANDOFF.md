# R2 RM composition handoff — S7 HOLD

Base: 9b661c1af4724b587b8216f6630a48459bfb2f81 (integration/r2-remediation).
Scope: fix/r2-composition, app composition and shared build/CI only.
Source revision and exact CI run IDs: see the RM pull request; no device, main, audit branch or other developer checkout was modified.

## Disposition
- R2-001: fixed in source and API 34 Robolectric regression. A resumed approving activity binds the service, rechecks permissions/channel/token, and requests ordinary service start; foreground promotion must succeed before ledger activation. Early stop releases pending ownership; stale stop cannot cancel another token. Real Puck OS promotion/permission timing remains S7.
- R2-005: fixed fail-closed composition input. F2 fresh press/release, 600 ms arming, 7 s timeout, ticket/lease/session identity, actual speaker release, and eligible status; Enter cancels/interrupts and never approves. RI must publish THINKING before dispatch of queued sensitive tools after audio drain (current Tick can leave SPEAKING until dispatch). Do not relax RM gate. Physical F2 accessibility and real dialogue remain S7.
- R2-013: open at RM integration boundary. RP a4b7f6b5e6bf40ecdcffbc4658ce3970c24d2aa2 exposes recoverAbandonedPartials(directory) and safe recovery before recording. Baseline removeAbandonedPartials deletes indiscriminately; deliberately not invoked. Add a direct idle startup recovery call after RP acceptance/merge, off main, no capture concurrently, expose counts; never export recovered artifacts implicitly.
- R2-014: local silent, local audio, explicit AI-ready audio; fixed session modalities and separate external consent.
- R2-018: terminal result only after matching current requested finalized nonempty MP4; historical file or AI-only finish does not imply new save. Engine's actual decodability validation remains RP's boundary.
- R2-020: hidden HUD stops assistant and revokes external consent; local recording continues only under foreground capture ownership and Android notification. Explicit stop is separate. Notification reports actual camera/mic and external approval (not transmission proof).
- R2-031: pinned Gradle 9.6.0 wrapper, strict module locks, dependency SHA256 verification (bootstrap from resolved repositories/cache, not independent publisher-signature attestation), API34 Robolectric runtime included. HEV pinned checkout, submodule/patch/build/input provenance and three ABI ELF/hash/license gate before Puck packaging plus final APK verification in Linux CI. Windows cannot build NDK29 Linux HEV. S7 signer must be provisioned and independently confirmed; ordinary CI debug APKs are ephemeral and not S7.
- R2-032: module/regression tests, Linux CI gates, and cross-lane accepted integration still required. S7 HOLD.

## Executed evidence
Original product source at detached exact base, test-only Gradle setup: copy tools/ci/r2_baseline_capture_probe.kt into app test sources, use Robolectric 4.15.1 with Android resources, run :app:testDebugUnitTest --tests '*R2BaselineCaptureProbe*'. 2/2 PASS means defects reproduced: disabled channel dispatches FGS then exits without promotion; early stop retains busy and exits without promotion. No physical system_server crash claimed.
R2CompositionRegressionTest: 11/11 PASS (actual launcher and Service.onStartCommand with fault injection at promotion; approvals and completion/mode tests).
python -m unittest discover -s tools/ci -p test_hev_provenance.py: 5/5 PASS.
Gradle 9.6.0 --offline --no-daemon --max-workers=2 --continue testDebugUnitTest :phone-companion:assembleDebug: BUILD SUCCESSFUL. Full XML: app 40, companion-transport 31, core-contract 18, feature-assistant 27, feature-utility 31, hardware 63, hud-renderer 31, phone-companion 1, system-control 21, wireless-bridge 28 = 291, zero failures/errors/skips. Bootstrap and strict verification runs passed. Clean Linux full APK + native gates pending CI.
Wrapper distribution SHA256 bbaeb2fef8710818cf0e261201dab964c572f92b942812df0c3620d62a529a01; wrapper jar SHA256 497c8c2a7e5031f6aa847f88104aa80a93532ec32ee17bdb8d1d2f67a194a9c7. Linux AAPT2 artifact SHA256 fa1014cb1431622d292ef55ba870e75882ea19987bec541698b912f446a2d08f fetched from configured Google Maven.
Host logs kept under RM checkout .git/rm-baseline3.log, rm-regression2.log, rm-full-bootstrap.log, rm-full-strict.log.

## Build/signing usage
Default build uses locked dependencies; optional MLKit profile must have its own verified lock set before use.
For S7 only: -PauraS7Signing=true; provision AURA_S7_PUCK_ and AURA_S7_PHONE_ KEYSTORE, STORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD, EXPECTED_CERT_SHA256 through operator-controlled environment. Cert fingerprint must match the independently approved value. Never commit passwords/keystore. No signer provision or installation performed.
Cross-lane accepted integration must regenerate/review locks and verification metadata if dependencies change, run all gates at the new exact SHA, record signed artifact identities, and pass independent re-review before S7.

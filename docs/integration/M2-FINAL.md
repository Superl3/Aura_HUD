# M2 integration report — recovery preview (HOLD)

## Verdict
Code integration and local build/test gate PASS; release/device gate HOLD.
This is not a release or independent audit. No installation, device permission changes,
root, firmware changes, or main merge were performed. The current main SHA remains
`3ced939706acd3290df41852f1654d7c6235e115`.

## Provenance
- M0 accepted contract: `59a75ce4bd4925a5bec75332994e78a925be0a3f`;
  integration target `integration/m-review-20261205`, handoff `4a9100a28012919b48fb5d3bf92a41977d2130d0`.
- A2 PR #10, C2 PR #9, M1 PR #11 are the verified submitted inputs.
  Earlier partial M2 PR #12 code head `1caecd24643c825dca4283619a035cf2f6de8e7c`.
- B2, D2, E2 remote branches were still at the M0 baseline on recheck.
  B2 (11 files) and E2 (16 files) were recovered as stable read-only copies of local
  uncommitted work, not merged independent PRs. Source byte hashes before integration
  changes are in [M2-RECOVERY-SOURCE-HASHES.json](M2-RECOVERY-SOURCE-HASHES.json).
  Original worktrees/branches were not modified.
- D2 was not submitted. M2 wired the existing D1 SpeechRecognizer provider to the
  M0 shared process arbiter, added explicit consent/permission and cleanup safeguards.
  This does not certify D2 or substitute for independent review.
- Recovery code head `2c03594a6dd785a219a139d9362e1ac0977910ff`,
  branch `integration/m2-recovery-preview`, draft [PR #13](https://github.com/Superl3/Aura_HUD/pull/13)
  targeting the review integration branch. PR #12 is partial and superseded for review.
  This report is a documentation follow-up to that tested code head.

## Finding closure matrix
Statuses below refer to source/host evidence, not DEVICE_VERIFIED.

| Finding | Recovery candidate status / evidence |
|---|---|
| F1 | M review exact-fit wrapping fix retained; utility tests pass. |
| F2 | M review page-index semantics retained; renderer/utility tests pass. |
| F3 | M review capture teardown exclusion retained in recovered B2; shared capture tests pass. |
| F4 | Authoritative notification snapshots per authenticated socket; discarded stale notification work, revision ordering. Real loopback replay regression and snapshot tests pass. |
| F5 | Authenticated generation/atomic state and queued imports; C2 tagged rendering, one-shot approved import and current generation check at application boundary. Device disconnect/privacy test remains. |
| F6 | A2 presentation-only host + one C2/M HUD owner; single routing/deadline; 19 app tests pass. |
| F7 | A2 ownership retry retained. Foreground epoch binding does not bypass XR owner. Native owner tests pass; actual runtime replacement remains untested. |
| F8 | Recovered B2 tracking support/permission/validity semantics and expiry; 27 hardware tests pass. |
| F9 | Recovered E2 records registered NSD name and treats discovery as hint, TLS pin as identity. Actual Android NSD collision/reconnect requires device test. |
| M1 | Real Native unmanaged launcher and explicitly separate Managed fallback/controls; merged and packaged manifest gates pass. |
| M2 | Same-session native tracking provider attached via B2 sink; epoch-specific lookup and JNI start epoch, two additional ingress tests pass. No second Native tracking session. |
| M3 | B/D1 actual provider injection of same process MicrophoneArbiter; explicit speech/model action, permission checks and lease retained through teardown. Independent D2 and real device exclusion remain open. |
| M4 | Default translation intentionally disabled. Optional ML Kit compilation, JNI packaging and 16 assistant tests pass; actual translation/model download and approval still open. |

The two E2 lost-ACK/reconnect fixture failures observed locally after source recovery
were addressed by draining obsolete wake signals and sending heartbeat only on idle,
instead of immediate redundant Ping after DATA. The inferred socket-close race is
not a measured device root cause. The original separate M review reproduction passed
2/2 before that change; after it, both fixtures timed out because their 3s receive budget
was shorter than the 8s heartbeat. The only change to that review reproduction is the
receive timeout 3s -> 12s and future wait 5s -> 15s; replay assertions unchanged.
Re-run on final production Wire: 2/2 PASS (17.754s). No notification-safety assertion removed.
The new snapshot fixture no longer requires an immediate Ping but retains ACK/empty-mailbox
and snapshot assertions.

## Actual provider matrix
| Path | Wired in recovery code | Remaining gate |
|---|---|---|
| Native HUD | A2 NativeHudHost / OpenXR VIEW quad | visible optics, real session teardown/retry |
| Tracking/input | B2 LiveHardware + epoch-bound native ingress; Managed existing M session | native extension/permission/flags on Puck; gestures disabled until calibrated |
| Utility | C2 real controller and tagged presentation | real key routing and navigation |
| Voice | Android on-device SpeechRecognizer, shared process mic lease | language/model/service and permission/revoke tests |
| Assistant | typed question, explicitly approved preview, provider credential/network checks | no real API credential/request exercised |
| Translation | default unavailable; separate compile-only ML Kit profile | independent approval and device use |
| Companion | E2 real Puck transport, TLS/NSD, phone relay, current snapshot/one-shot text import | pairing, same-LAN behavior and Android listener/permission tests |
| Camera/raw PCM | B2 provider code included, no speculative always-on capture | deliberate-use device tests; do not infer feature availability |

## Executed local checks
Windows JDK 17, Gradle 9.6.0, compile/target 36, Puck min34, Jetpack XR 1.0.0,
NDK 27.0.12077973, CMake 3.22.1, OpenXR loader 1.1.65.
- `testDebugUnitTest :app:assembleDebug :phone-companion:assembleDebug`: BUILD SUCCESSFUL,
  150 tests, 0 failures/errors/skips. Counts: app 19, core 16, renderer 21, hardware 27,
  utility 31, assistant 17, transport 18, phone 1.
- Native C++ mailbox/frame policy host test PASS (g++ C++17, warnings as errors).
- M replay reproduction 2/2 after timing-only fixture adjustment.
- Actual merged manifest and packaged APK inspected; Native unmanaged, Managed explicit,
  Controls Home Space, single optional libopenxr.google.so, arm64 native HUD library.
  RecognitionService query present; default profile resolved dependencies checked.
- `-PauraMlKitTranslationApproved=true :feature-assistant:testDebugUnitTest :app:assembleDebug`
  BUILD SUCCESSFUL; 16/16 assistant tests and libtranslate_jni.so in APK. Build flag only
  for compilation verification, not a license/production approval.

| Local artifact from tested code head | Bytes | SHA-256 |
|---|---:|---|
| Default Puck | 61617663 | `3cfd2d684c0847d5aa8858524bc49cc91313a7d8a253f1305bcbf178cfa290fb` |
| Default Phone | 7284409 | `ee76f6a2bddab6fa76e8a334ab53009ba1444a4e82236c257770a2641e5abd02` |
| ML Kit compile-only Puck | 124281173 | `1eb20e9c40cec6e2eb97b5d600cd169ac3e55de49a92c0be8bf0e3ec8a19866f` |

Default APK copies and evidence preserved separately before optional-profile build.
These are debug artifacts, not approved release artifacts.

## Remote CI
Partial PR #12: push 47422213455 PASS, PR 47422312767 PASS; different code,
not evidence of recovery source. Recovery push
[47424697377](https://github.com/Superl3/Aura_HUD/actions/runs/47424697377)
and PR [47424735614](https://github.com/Superl3/Aura_HUD/actions/runs/47424735614)
were in progress when last checked. Do not assert remote PASS or artifact IDs
until completed. A later documentation-only commit may trigger its own CI.
Use the exact run/head and CI-produced build-info/checksums when obtaining artifacts.

## S6 and independent audit gate
1. Independent reviewer reads PR #13 full diff, M0 handoff, stock device evidence,
   recovery source provenance, test results, F1-F9/M1-M4 and changes to JNI and TLS,
   lease and generation boundaries. Reconcile submitted B2/E2 when available;
   review D1 recovery/D2 differences and translation approval independently.
2. After acceptance for a device-test build, identify exact default Puck/Phone APK
   and checksums, verify package/signing/install compatibility, do not remove user
   data without consent. Use real stock devices with no root or firmware changes.
3. Puck: visible VIEW-relative HUD, launch/exit, dark environment, tracking permission
   deny/grant/revoke, loss/reacquisition, pause/resume/Activity replacement, no parallel
   Native/Managed sessions; explicitly request Managed fallback and return.
4. Input/navigation: actual Puck physical keys/touchpad event mapping; one action per
   input, mode/idle/selection; teleprompter pages, memo; gesture calibration before enabling.
5. Speech: explicit user action only, offline service/model availability, Korean/English,
   cancellation/permission revocation, capture vs recognizer mutual exclusion and teardown.
   No automatic network fallback or raw audio upload. Test optional translation separately
   only after approval. Use synthetic text for any assistant tests.
6. Phone: paired test phone on same LAN, TLS/pin, NSD name collision, notification access
   and allowlist/body policy, empty snapshots, offline removal/reconnect, revocation,
   stale generation invalidation, approved and rejected text import. Synthetic fixtures only.
7. Capture exact build SHA, artifact/run IDs, sanitized logs and user-observed visual
   evidence. Classify each gate DEVICE_VERIFIED/FAIL/BLOCKED rather than treating CI
   as device verification. No main merge before review and required S6 passes.

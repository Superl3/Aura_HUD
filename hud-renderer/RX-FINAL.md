# RX R2 remediation — lane handoff

Base: `9b661c1af4724b587b8216f6630a48459bfb2f81` (integration/r2-remediation).
Audited source: `48545bd026fcb2dd3bca999769461f9d566d4fa0`.
Branch: `fix/r2-xr-resilience`. Target: `integration/r2-remediation`.
Scope: hud-renderer and one hardware tracking regression. No app, shared CI,
media/AI/network implementation, audit branch, main or physical device changes.
This is a source repair submission, not S7 acceptance. The immutable source SHA
and exact remote CI run IDs/conclusions are recorded on the lane PR; the report
itself is part of that SHA (a commit cannot contain its own hash).

| Finding | Disposition (RX scope) | Source / regression evidence | Remaining gate |
|---|---|---|---|
| R2-008 | FIXED_CODE; DEVICE_PENDING | NativeTracking.h and OptionalHands.h isolate optional create/locate/destroy errors; partial create cleanup; failed child destroy disables hand use and quarantines that child until parent teardown; head locate failure retires only the tracking capability. New generation reflects capability downgrade. Explicit XR_SESSION_LOSS_PENDING (positive), XR_ERROR_SESSION_LOST and XR_ERROR_INSTANCE_LOST remain terminal. Actual TrackingSampler injected-result test uses pinned OpenXR and NDK JNI declarations; no Fake production controller. | Observe actual runtime over long tracking, optional errors where reproducible; verify SDK capability and gestures. |
| R2-009 | FIXED_CODE; DEVICE_PENDING | SessionCycle event disposition is used by actual xrPollEvent loop. STOPPING retires tracking and calls xrEndSession once; IDLE polls same session/owner (50 ms after first READY); next READY begins same session, resets uploaded revision, fresh tracking generation after focus. No automatic recreate; initial READY timeout 45 s, explicit stop deadline 5 s, loss/EXITING terminate. Release/Debug event regression and EpochTrackingIngressTest plus same-foreground hardware mailbox regression reject stale generations. | Resumed activity display sleep, detach/reconnect: record STATE transitions, repeated recovery, single owner, old generation drop. Real loss is not promised to auto-recover. |
| R2-019 | FIXED_CODE; DEVICE_PENDING | UploadedRevision records submitted revision + hide epoch. Visible A→B during A upload can submit A this frame, next frame uploads B. Hidden/cancel or hide→show during upload may never reuse A. Recheck latest mailbox at final submission boundary. Host mailbox regression runs with NDEBUG as well. | Streaming captions/teleprompter and rapid hide/show; capture native layer/upload counts and visually check flicker. A frame already submitted to the runtime cannot be retroactively withdrawn. |
| R2-020 | RISK_MITIGATED (renderer); DEVICE_PENDING/RM | Preserve existing HIDDEN zero-layer policy; do not introduce always-on XR chips without approval. Visible status projection from actual supplied states only, UNKNOWN stays distinct. HudExpandedUxTest with all activity active verifies hidden null, visible REC/TX/MIC/AI/NET labels, interruption null. No changes to app status mapping or FGS. | RM owns actual microphone/transfer/notification truth, app mapping and final policy; S7 verify real visible status and FGS/system indicators while hidden. |
| R2-030 | RISK_MITIGATED; DEVICE_PENDING | LatestRaster: one worker and one replaceable pending request; strict latest identity, token and foreground fences, synchronous hide, no stale callback. Bitmap/StaticLayout/RGBA now off Main for Native; main JNI publication remains bounded 2 MiB. RASTER logs first/every 30th processing time, no payload. HudColor encodes linear-light premultiplied RGB to sRGB bytes, alpha stays linear. Prefer GL_SRGB8_ALPHA8 if offered; GL_RGBA8 fallback decodes bytes using LUT before acquisition, reused scratch; probe opaque primaries unchanged. Kotlin gray ramp/alpha and native fallback regression. | No optical correctness or performance claim without S7: measure gray ramp/alpha edges (both formats if available), actual RASTER and XR_PERF times/p95, rapid 250 ms updates and dropped/coalesced updates. Strict newest-result coalescing can skip intermediate visible pages; if sustained raster exceeds update cadence, measure latency/starvation before tuning. Managed fallback is not changed. |
| R2-032 | FIXED_CODE (native scope); DEVICE_PENDING/RM integration | CHECK evaluates side effects in release, host script resolves source paths from its own location and LF checkout, runs Debug + -O2 -DNDEBUG. Native module Gradle extracts exact OpenXR catalog AAR and pinned NDK JNI headers for actual TrackingSampler fault-injection host test on Linux, without modifying shared workflow. Hardware generation regression uses real NativeTrackingMailbox. | Exact integrated Linux CI and other lanes' cross-boundary gates remain RM responsibility. |

## Reproduction and validation

- Baseline NativeTracking.h compiled with the new actual TrackingSampler
  harness and pinned headers: first injected second-hand create failure aborts
  with std::runtime_error: xrCreateHandTrackerEXT (reproduced source defect).
- Baseline HudMailbox.h: visible A upload + publish B before submit yields
  `baseline visible during upload: 0` (reproduced layer omission).
- Baseline `g++ -DNDEBUG -std=c++17 -Wall -Wextra -Werror ... mailbox_test.cpp`:
  failed due to unused variables after asserts removed side-effect calls.
  Original Windows CRLF script also failed with `pipefail\r`.
- Windows isolated checkout, JDK 17, SDK 36, NDK 27.0.12077973, Gradle 9.6.0,
  pinned OpenXR loader 1.1.65; WSL Ubuntu 24.04 g++ host tests.
- `gradle --offline --no-daemon --console=plain :hud-renderer:extractNativeHostHeaders :hud-renderer:testDebugUnitTest :hud-renderer:assembleDebug :hardware:testDebugUnitTest`:
  BUILD SUCCESSFUL, 63 actionable tasks (3 executed, 60 up-to-date after
  earlier successful Android ARM64 native compile and tests); hud-renderer
  38/38, hardware 64/64, no errors/failures/skips. Prior final-source build
  after lifecycle updates compiled CMake arm64 and Kotlin tests successfully.
  Existing SDK emulator.backup warning and Gradle deprecation are unrelated.
- From repository root, with RX_NATIVE_HEADERS pointing to Gradle-extracted
  hud-renderer/build/native-host-headers:
  `bash hud-renderer/src/test/cpp/run-host-tests.sh`:
  native mailbox/frame/lifecycle/optional tracking/color PASS and actual
  TrackingSampler fault injection PASS, both Debug and Release (four PASS).
- New Kotlin tests: EpochTrackingIngressTest.stopAndReadyInSameForegroundCreateFreshTrackingGeneration;
  TrackingControllerTest.sameForegroundXrRestartRetiresOldGenerationAndPendingFrames;
  HudExpandedUxTest.activeMediaDoesNotOverrideHiddenLayerContract;
  LatestRasterTest (three tests); HudColorTest (two tests).
- Actual TrackingSampler fault harness injects XR_ERROR_LIMIT_REACHED,
  XR_ERROR_TIME_INVALID, XR_ERROR_RUNTIME_FAILURE and all three explicit loss
  results at create/locate/destroy, plus focus suspend/reentry and head degrade.
  Runtime and JNI callbacks are injected endpoints, not physical runtime; actual
  Android Native library builds separately. No live Android/OpenXR device claims.

## Integration review notes

- Optional-feature downgrade lasts for the native worker/session lifetime
  rather than repeatedly trying a failed hand tracker; failed destroy is retried
  once at teardown. Parent session/instance teardown ownership checks remain
  unchanged. Actual permission and foreground checks still gate delivered
  frames at JNI; no changes to media grant/epoch or Native/Managed selection.
- RM must not use a rendered page timing estimate as proof of affirmative
  consent/preview visibility (R2-005). Raster is asynchronous and visible
  revisions may coalesce; approval remains owned by the app and must be
  guarded by actual prompt identity and deliberate fresh input.
- No app install, ADB, real camera/mic/AI or optical test performed. S7 remains
  HOLD pending full integration, independent re-review and device acceptance.

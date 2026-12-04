# B2 — Hardware, Tracking & Shared Capture handoff

Repository: Superl3/Aura_HUD. Branch: feature/b2-hardware. PR target: integration/m-review-20261205.
Base code SHA: 59a75ce4bd4925a5bec75332994e78a925be0a3f. M0 final handoff read at 4a9100a28012919b48fb5d3bf92a41977d2130d0.
Scope: hardware/ only; F8/M2/M3. Preserve F3. No changes to shared contract, SDK/NDK, Manifest, A2/D2/M1, or main.

## M1 integration API

M creates one process-scoped MicrophoneArbiter (e.g. application-owned composition singleton), not one per Activity. Supply it to B and D.

```kotlin
val microphone: MicrophoneLeaseProvider = processMicrophoneArbiter
val hardware = HardwareModule.create(
    context = activity,
    microphone = microphone,
    gestures = GestureConfig(), // disabled until T calibrates physical gestures
    pinch = PinchConfig()       // disabled until T verifies pinch
)
// On explicit foreground activation, BEFORE starting A2:
val foreground = hardware.start()
val sink: NativeTrackingSink = hardware.nativeTrackingSink(foreground)
// A2 NativeHudHost(activity, sink, onInterruption) accepts this exact contract.
// A2 host captures sink in constructor: create it after B.start(), and close/recreate
// per foreground activation (or A2 captures a fresh sink per worker run).
// On pause/exit: hardware.stop(); cancel and join all feature capture/input collectors;
// close native host; do not force-release either XR or microphone ownership.
// On destruction: hardware.close().
```

Do not retag old callbacks with a new foreground token. One bound sink can consume multiple fresh native TrackingGeneration identities (e.g. LOCAL reference change) during its same foreground lifetime. Old adapter after pause/restart is inert, including a delayed first start. A2 alone owns the Native session, LOCAL reference, XR_EXT_hand_tracking negotiation and flags; B uses only NativeTrackingFrame data and never creates a session. A2 currently exposes NativeHudHost constructor with fixed sink; M must bind new sink for each activation and ensure A2's ownership retry handles old native teardown. No double session.

Observe `hardware.tracking: StateFlow<TrackingSnapshot>` for explicit nullable current head pose, orientation usability, pinchHands, head/hand availability and current native generation. `HardwareProvider.headPose.poses()` is legacy valid-only, not a loss signal; M must clear its consumer's pose when snapshot.headPose is null, including managed fallback. `hands`/handSamples include only complete normalized poses (Native: only the two available tip joints; managed: complete available joints). Position-only pinch remains valid even when no joint orientation is usable. M should collect input only for the current foreground and dispatch once into its C/D policy; manual input remains M-owned. No touchpad mapping or head/pinch gestures enabled by default. `hardware.calibrateNeutral()` requires a current usable orientation and deliberate user calibration; neutral offset clears on new reference/session and permission change. Keep manual input as fallback.

Managed fallback only after Native owner fully releases XR: configure the M-owned Jetpack Session, then call `attachManaged(session, headEnabled, handEnabled, headSupported, handSupported)`. A configured feature implies support; false configuration alone is not proof of unsupported hardware. Pass false support only for known unsupported, null if unknown. No second session. Managed adapter preserves the runtime's perception-space pose and publishes explicit loss; Native uses LOCAL as frozen contract. On grant after a disabled managed configuration, M must reconfigure and restart attachment; B cannot configure M's session.

## Tracking behavior / capability

- Bounded 64-frame Native mailbox (nonblocking worker handoff), foreground token and generation identity at ingress; a new start/end invalidates queued and already-dequeued batches at consumer boundary. Overflow clears retained frames and resets detectors; never treat a queue gap as continuous dwell.
- Serialized consumer checks actual permission and receipt timestamp (elapsedRealtimeNanos), rejects old/duplicate/out-of-order/future receipts and samples older than 300ms; no use of predictedDisplayTimeXr. Tracking refresh every 25ms while active, plus on each sample and permission-result refresh; idle expiry has scheduler/poll latency, not a hardware timing guarantee.
- Finite, tracked AND valid orientation normalized before pitch; usablePose required for full legacy HeadPose. Orientation-only sample can drive head gesture but full headPose capability is UNAVAILABLE and snapshot explicitly reports orientation usability. Pinch requires active hand and both usablePosition tips; no quaternion required for pinch. No invented position/orientation, no last-known coordinates treated as current.
- F8: inactive/closed UNKNOWN; known unsupported UNAVAILABLE regardless of permission; supported denied PERMISSION_REQUIRED; supported granted awaiting first sample UNKNOWN; current usable data AVAILABLE; lost/stale UNAVAILABLE; actual managed stream failure ERROR. Native contract has no error callback: A2 terminal renderer interruption belongs to M; session end is loss. Permission change invalidates cached samples and rejects receipts before observed grant.
- Gesture defaults unchanged: look/nod/pinch disabled. Explicit neutral calibration, dwell/hysteresis, loss/rearm, global 180ms minimum and 450ms same-kind duplicate gate; timestamp reversal/duplicate rejected. Physical touchpad selection stays explicit by device/source; no guessed keycodes/private services/system reserved gestures. S input attribution was NOT_TESTED.

## Microphone / media

- M1/D2 inject same process MicrophoneLeaseProvider. Real B audio source acquires PCM inside pcmCapture before opening AudioRecord; no raw AudioRecord flow exposed, no double acquisition. D2 acquires SPEECH_RECOGNIZER internally; B's deprecated tryAcquireExternalMicrophone only delegates to same arbiter for legacy use, never wrap D2 with it. Busy acquisition returns an empty stream; no implicit retry.
- F3: keep NonCancellable joins of producer/lifecycle/permission monitor; release only after source cleanup returns. If release cannot be confirmed (e.g. exception), retain lease fail-closed (ERROR in current generation) until process exits; no forced release. Stop/revoke/cancel invalidates collection and requires explicit re-initiation.
- Camera separate process-local gate, not microphone arbiter; hold through actual CameraDevice.onClosed and image-worker join; late open closes handle, late configuration cannot start capture. Missing close acknowledgement keeps gate busy, not a forced unlock. M must cancel/await collectors outside B lifecycle lock. Foreground and permission check before capture and during capture; no auto capture at startup and no raw frame/PCM logging.
- S evidence: API34 Puck, Jetpack XR 1.0.0 managed head/hand samples and native VIEW-relative quad visual success are separate diagnostics. S3 ID0 single YUV frame twice and PCM 16,000 samples at 16k mono. New B2 native head/hand extension support, ongoing capture, media quality and Gemini coexistence are NOT_TESTED. DEVICE origin is source, not DEVICE_VERIFIED classification.

## Changes and regressions

TrackingController.kt, NativeTrackingMailbox.kt, LiveHardware.kt, TrackingInput.kt, TouchpadInput.kt, HardwareModule.kt, CaptureGate.kt, AndroidMedia.kt, TrackingControllerTest.kt, SharedCaptureTest.kt, README.md and this handoff.
Existing 12 HardwareTest methods including F3 are unchanged. Added 10 tracking/permission/generation/mailbox tests and 5 shared capture tests. Standalone Kotlin 2.2.10/JUnit with actual core-contract, pure tracking/capture/conversion sources: 27/27 PASS. Local pinned Gradle 9.6.0/Android SDK36 compiled B including AndroidMedia/LiveHardware and produced debug AAR; initial Windows test executor failed to launch due inherited PATH quoting, not test assertions. Final Gradle/CI results and exact code provenance recorded separately below.

## T device gates (not exercised by B2)

- Exact merged Puck APK SHA, native extension and head/hand support, permission denial/grant/revoke, validity/tracked flags, LOCAL reset, rapid pause/resume, delayed callbacks, stale/invalid pose, actual sign/neutral/dwell and false positives, two-hand pinch including one-hand loss; managed fallback explicit pose loss.
- Physical Puck pad attribution, tap/swipe/scroll/long press/cancel, M manual action not doubled, low-light tracking loss and recovery. Gesture thresholds are engineering defaults, not calibrated user settings.
- User-initiated AudioRecord 16k mono quality/sustained capture, SpeechRecognizer lease contention both directions, revoke/cancel/reopen including real cleanup, actual Gemini/system coexistence (arbiter only excludes app-owned routes).
- Camera2 ID0 image quality/color, sustained capture, pending open/late close, foreground stop/revoke/reopen, simultaneous permitted Native rendering and capture; no saved media or private logs.
- T tests only; no ADB, permission grant, rooting, firmware/device setting changes in B2.

## Provenance

Code commit, PR and CI are recorded after remote push. Main and integration target are not merged by B2.

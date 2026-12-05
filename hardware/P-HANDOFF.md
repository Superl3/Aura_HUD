# P — Shared camera, recording and audio engine

Base: 4b8019419dc2c947ae84d814ec0f2ed063aea270 (S6).
Head: feature/p-media-engine; target: integration/m3-ai-media. P owns hardware/ media only.
This is source/host implementation evidence, **not device verification**.

## Inputs and observed device constraints

Read CAMERA_AUDIO_MATRIX, HARDWARE_MATRIX, PERMISSION_MATRIX, S6-INPUT-AND-GESTURE,
app-api-evidence, B2-HANDOFF, MODULE_CONTRACTS, M0-HANDOFF and M2-FINAL at base.
S3 verified ordinary Camera2 IDs [0,1,11]; ID0 back/YUV, one 320x240 YUV frame
on each of two opens. ID1 front, ID11 no advertised YUV. Sensor dimensions,
actual FOV, 1080p30, combinations, concurrent Native XR, image color and long
capture were NOT_TESTED. S3 acquired 16,000 mono PCM samples at 16k with built-in
mic route. ToneGenerator returned true; physical output/audibility NOT_TESTED.
S6 Native VIEW and gesture evidence does not prove concurrent media.
No rooted/private HAL, MediaProjection workaround, or firmware changes.

## P API — M3 integration request

P local implementation types in package io.github.superl3.aurahud.hardware.
M3 owns the public core-contract, app/service/factory and Manifest. The M3
shared-contract branch was not available remotely at initial development;
these are adapters to map onto M3's final ABI, not a competing public contract.

```kotlin
val engine = PuckMediaEngine(applicationContext, processMicrophoneArbiter)
val authorization = MutableStateFlow(MediaAuthorization())
val request = MediaCaptureRequest(
    recordingFile = File(applicationContext.filesDir, "recordings/test.mp4"),
    recordAudio = true, aiImages = true, aiPcm = true
)
// Only after explicit local consent, visible runtime permission grant and
// verified eligible foreground service start:
authorization.value = MediaAuthorization(captureAllowed = true, localRecordingAllowed = true)
val run = engine.start(serviceScope, request, authorization)
// Separate external image/voice consent AND authenticated AI/transport generation:
authorization.value = authorization.value.copy(imageEpoch = 1, pcmEpoch = 1)
val imagesJob = serviceScope.launch { run.imageFrames().collect { frame ->
    if (run.canSend(frame)) /* provider: revalidate immediately at actual send */
        Unit
} }
val pcmJob = serviceScope.launch { run.pcmFrames().collect { frame ->
    if (run.canSend(frame)) Unit
} }
// Disconnect/revoke: invalidate epoch before cancelling network queues/collectors.
authorization.value = authorization.value.copy(imageEpoch = null, pcmEpoch = null)
val result = run.stopAndJoin() // user stop, not HUD hide
```

- M3 must inject the SAME process-wide MicrophoneLeaseProvider used by legacy PCM
  and SpeechRecognizer; never wrap P in another PCM lease. P's CameraOwnership
  also guards the legacy AndroidMedia CameraSource. One process-scoped composition.
  Do not start legacy cold streams in parallel with P; use the P session flows.
- M3 owns service and consent lifetime. captureAllowed is an explicit live capture
  eligibility assertion (visible app or correctly typed active FGS), NOT merely
  the runtime permission. Keep independent localRecordingAllowed, external image
  and PCM epochs. Runtime permissions are additionally checked inside P. Revoke
  capture or local recording consent to stop; don't set captureAllowed false
  just because HUD hides if the FGS is still eligible and local consent persists.
  For app-only AI capture, loss of a requested modality's grant ends the session.
  External epoch invalidation during local recording does not stop locally
  consented recording; optional AI-only mic is released when its epoch is cleared.
- Every new external authorization or authenticated connection MUST have a strictly
  increasing positive epoch per modality. Never re-use after revoke, even if a
  StateFlow conflates rapid null/regrant. Only fresh post-fence samples can be sent.
  M3/I/E3 must cancel queued sends and invalidate epoch before disconnect and
  validate at the final network boundary; P cannot recall a frame already accepted
  by a remote service. No automatic restart, reconnect replay or network code in P.
- Preconfigure requested video/image surfaces at start; cannot add tracks/surfaces
  mid-session. Set aiImages=true if user plans simultaneous vision during recording;
  no JPEG conversion/export until independent epoch grant plus subscriber. A new
  session is necessary to add a modality not configured at start. No silent
  single-stream downgrade when simultaneous capture was explicitly requested.
- MediaState exposes STARTING/ACTIVE/STOPPING/FINISHED/FAILED, actual first camera
  capture, PCM read and muxed video sample flags, video/audio/image counts, crop,
  chosen profile, route/effect flags, timing, issue/end and final file. ACTIVE is
  not proof of first frame. UI must use actual booleans, not just request/phase.
  Camera active/mic active/recording active are local observation, **not** network
  transmission or device-verified flags. M3/I/E3 own actual transmitted state.
- Images: JPEG <=640x480, max 2 Hz, one bounded shared slot, per-consumer byte
  copies, no replay, sequence (gaps possible), generation, epoch, elapsed realtime
  nanoseconds, final send freshness <=1.5s. Pcm: signed little-endian mono 16k,
  320 samples/20ms, <=250ms age, generation/epoch/sequence, independent copies.
  A slow subscriber loses frames, never blocks encoder; I must treat PCM sequence
  gaps explicitly (no concealment by P) and use appropriate rate conversion.
  Stream collection completes after capture cleanup; cancel all downstream jobs
  promptly on epoch change and don't persist or log payload.
- Playback: engine.speaker.play(responseGeneration, sampleRate, Flow<PlaybackPcm>,
  allowed = { ... }) is suspending. 16k/24k/44.1k/48k s16le mono, each chunk <=200ms;
  same generation only, no replay. Call with one process speaker owner, bounded
  upstream, new generation for each response. Barge-in = cancel and join job;
  focus loss/duck/revoke cancels/flushes; no forced route or global MODE changes.
  Check state.playing + end and actual route; physical speaker and AEC efficacy
  unverified. P doesn't start voice sessions or acquire mic for playback.

## Camera/recording design

- Camera inventory: ID, facing, active and pixel arrays, physical sensor size,
  focal lengths, orientation, timestamp source, hardware level, advertised AE
  ranges, YUV and MediaCodec sizes/min durations. No actual FOV invented.
- Prefer ID0 and 1080p30 hardware AVC, then advertised smaller/rate alternatives.
  CameraDevice.isSessionConfigurationSupported when available plus actual
  onConfigured/setRepeatingRequest; serial cleanup before retry, no double open.
  Single CameraCaptureSession contains direct AVC input Surface and optional low
  resolution ImageReader. No XR framebuffer, MediaProjection or GPU readback.
  Request zoom 1 and video stabilization off where supported; actual sensor crop
  is reported. Sensor metadata cannot substitute for physical FOV measurement.
- Camera outputs explicitly use API33 TIMESTAMP_BASE_MONOTONIC; AudioRecord
  requests TIMEBASE_MONOTONIC. One session origin for MP4 PTS, audio sample-index
  anchor, hardware timestamp preferred, fallback marked AUDIO_ESTIMATED with
  drift observations. Outbound timestamps mapped to elapsedRealtime. No assumed
  cross-device time equivalence or guaranteed sync. AAC LC 16k mono, AVC Surface.
- File destination restricted to app filesDir/externalFilesDir, unique .mp4.
  Hidden .aurahud-*.mp4.partial in same directory until both EOS, valid tracks,
  monotonic PTS, first AVC keyframe, muxer stop/release and final no-replace move.
  Abort deletes partial. On process death an incomplete partial may remain;
  M3 can explicitly call removeAbandonedPartials(recordingDirectory) only after
  verifying no capture owner. No recovery claim for interrupted MP4.
- Low storage: require >=128MiB at start; stop/finalize at <64MiB. Severe thermal
  stops/finalizes, duration cap default 2h (request configurable 1s..4h), camera
  no-frame/codec/audio stall watchdogs and failures, sanitized statuses.
  On abnormal encoder/camera/storage failure no successful file claim.
- Close microphone after producer stops; retain arbiter on unconfirmed release.
  Camera device close acknowledgement + image worker join before releasing camera
  gate; retain camera/Surface if close not confirmed, fail closed until process
  exit. Bounded camera callback waits do not grant ownership on timeout.

## MediaProjection (research; not verified on Puck)

P exposes hasDigitalScreenRequestApi() only. Presence of manager is not proof
that XR Full Space content or a particular window can be captured. Android API34
requires new user approval for each capture, one use of result token and one
createVirtualDisplay per MediaProjection, registered Callback.onStop; FGS type
mediaProjection and permission. M3 owns this optional Activity/FGS flow. Separate
source ID DIGITAL_SCREEN, never classify as reality camera. Do not use any
protected content or bypass black/secure output. S7 should use an approved
synthetic app/window only, report whether actual app/display/Native layers appear,
resize/stop behavior and black outputs without persisting screenshots.
Official refs:
- https://developer.android.com/media/grow/media-projection
- https://developer.android.com/about/versions/14/behavior-changes-14
- https://developer.android.com/reference/android/hardware/camera2/params/OutputConfiguration

## M3 Manifest and service request

M3 only: camera/microphone runtime permissions, FOREGROUND_SERVICE,
FOREGROUND_SERVICE_CAMERA and FOREGROUND_SERVICE_MICROPHONE; non-exported
service foregroundServiceType camera|microphone, start while while-in-use
permissions and foreground-start rules are satisfied. Post ongoing notification
with explicit stop and media status; request notification permission as applicable.
If optional screen probe is wired, separate mediaProjection service type and
FOREGROUND_SERVICE_MEDIA_PROJECTION plus fresh Android approval. No broad
storage permissions. Native XR remains independent and single-session.
No changes by P to app/, core-contract/, shared Gradle, Manifest or CI.

## S7 gated test plan (after M3 composition)

Do not install/launch or request device permissions from this P session.
S7 must coordinate actual device use, exact APK provenance, visible consent and
synthetic scene/audio. Avoid real private scene/audio and don't upload raw files.
1. Enumerate actual camera profiles, physical dimensions, FPS, active crop and
   real encoder+YUV accepted combination; compare native scene and full optical
   target chart by physical known-angle markers. Verify orientation, color,
   1080p30 or actual negotiated fallback, measured FOV and dropped-frame counters.
2. Record 5min local MP4, then 30min with AI image + PCM subscribers and speaker
   synthetic tones/speech. Native VIEW HUD visible/hidden independent from recording.
   Verify video/AI frame cadence, file size, start/end PTS, A/V offset/drift with
   simultaneous clapper/flash, muxed sample counts, camera capture failures and
   temperature/thermal status. Decode/play final MP4 and inspect stream metadata.
3. Slow/disconnect/reconnect synthetic provider; verify local file still grows,
   old epoch frames never transmitted, reconnect needs fresh epoch and approval
   policy. Track image/PCM seq gaps; no stale buffers sent.
4. Revoke external image/audio consent separately during local recording; confirm
   only local-authorized tracks continue. Revoke actual camera/mic permission,
   app-background eligibility, competing camera/system service; stop/finish or
   controlled failure, actual lease exclusion and no early reopen. Recognizer
   contention both directions; no double microphone. Gemini coexistence separate.
5. Barge-in/focus loss, route/volume/audibility, AEC/NS effect activation and actual
   echo using approved synthetic audio. Do not infer echo suppression from flags.
6. Storage/thermal/stalled encoder, abrupt process kill (partial not completed),
   explicit cleanup on restart; no corrupt file advertised as success.
7. Separate optional MediaProjection approved synthetic app; no protected content.

Record only sanitized numeric counters, SHA/run ID, user-observed outcome,
DEVICE_VERIFIED/FAIL/BLOCKED/NOT_TESTED for each. No device tests run in P yet.

## Host validation

Android SDK36, min34, pinned Gradle9.6.0 / Java17. First Kotlin compilation PASS.
Hardware test run: 41/41 (12 HardwareTest, 5 SharedCaptureTest, 13
TrackingControllerTest, 11 MediaEnginePolicyTest), 0 failures/errors/skips.
Tests cover pure shared ownership, epoch/freshness, bounded fanout, owned buffers,
no replay, completion, sample clock drift/fallback, PTS monotonicity, image size
selection and independent consent. They do not execute real Camera2/codec/audio
drivers. Full local/CI run and exact SHA recorded in PR evidence.

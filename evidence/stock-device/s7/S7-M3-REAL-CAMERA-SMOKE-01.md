# S7 M3 — real camera recording smoke test

Date: 2026-12-05 KST
Device: previously identified Puck-A, Android API 34. Target scene explicitly confirmed by wearer before capture.
Code SHA: e1040eacee5c07b743093935f45c59c082251ad7
Installed Puck local-default APK SHA256: 2505ddc0134fdfc1f1887b69f18d040923ae1880cc1277581ad6ec378800f8dc
CI: 47488345900 SUCCESS (same-source, different signing/build artifact); PR 22.
No developer worktree changes, no API calls, no microphone capture, no external media transmission.

## Observations
1. 16:09:35 touch-based confirmation attempt: no service, no completed file. UI status later IDLE. Input automation problem; not evidence of camera engine failure.
2. 16:14:08 verified keyboard focus on affirmative camera-only consent, Enter. FGS active with type 0x40, ID 3301, one notification action; UI REC ON | ACTIVE | CAM=true MIC=false; Android CameraService confirmed app client Camera ID 0. Touch-based stop command did not produce observed service termination. Safety force-stop ended capture; no completed file, one app-private orphan .partial (17,280,948 bytes) remained. Cause of touch action not established. Abrupt termination recovery/orphan handling remains a release test; do not silently recover or export unfinished video.
3. Relaunched same APK preserving data. Keyboard focus verified on video-only start; affirmative dialog verified, Enter at 16:17:28.985 KST. UI REC ON | ACTIVE | CAM=true MIC=false; active camera-only FGS. Focus verified on stop/finalize MP4 at elapsed 11053 ms, Enter. UI REC OFF | FINISHED | CAM=false MIC=false; service absent. CameraService disconnect at 16:17:44. No fallback force-stop in successful run.
4. Newly finalized file Aura-76058b5f-f920-42e8-b3b6-340f35cc55d8.mp4; 11462234 bytes; SHA256 d0344384612ae8d54cb23aa3028a6dedcb62c1f3f2302ed339cce0e28fc333f8. Copied only this approved test MP4 to Windows temp via binary adb stream; verified exact hash. Full ffmpeg decode (-xerror) successful. Temp copy removed (verified). Original finalized test file remains in app-private Puck storage; report contains no pixels/audio or private scene content. Prior orphan remains; do not delete user files without authorization.
5. ffprobe: H.264 yuv420p, 1920x1080, nominal 30/1, avg 27990000/932867 fps, duration 10.365189s, 311 frames declared and decoded, one video stream only, total bitrate 8846714 bps. 311 frame timestamps; gap min 26.612ms, mean 33.329ms, max 40.011ms, 0 gaps >50ms. This does not measure sensor-side loss or guarantee no duplicated images.
6. Battery 100%, 36.0 C, thermal status 2 at checks; insufficient to establish sustained recording thermal performance.

## Verdict
DEVICE_VERIFIED: camera-only live capture, FGS camera type, app-recorded active flag, normal keyboard-driven stop and finalization, camera release/service exit, local MP4 integrity and full decode at 1080p nominal 30fps.
PARTIAL: touch/physical control interaction, abnormal-process-death cleanup, visual content/FOV (no visual scene comparison), short recording thermal/throughput only.
NOT_TESTED: 5min/30min, actual display playback on Aura, audio recording, audio/video drift, physical FOV relative to stock XR recording, HUD hide during recording, simultaneous AI, live permission/network recovery.
HOLD: M3 product release. A short decode PASS is not full S7 acceptance.

## Follow-up for P / M3
S7-M3-SMOKE-01: abrupt force-stop leaves a private .partial from active encode; review recovery/storage limits and safe cleanup on next launch, with explicit non-export of unfinished artifacts. Touch stop attempt could not be validated as delivered; keyboard stop works; investigate wearer UI reachability and target interaction without claiming a service teardown defect. Add measured stop/close completion and bounded lifecycle test for normal/abnormal stops.

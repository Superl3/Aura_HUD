# RP ? R2 media remediation handoff

Base: 9b661c1af4724b587b8216f6630a48459bfb2f81
Source repair: 866cbc6e22083479bbb9dfedd3b2ca1d22f4ede0
Lane: fix/r2-media -> integration/r2-remediation.
Only hardware/ changed. No device, audit branch, main, app, core-contract or other lane mutation.
This is a code candidate for RM review, not S7 acceptance.

## Dispositions

| ID | RP disposition | Production change / residual |
|---|---|---|
| R2-003 | FIXED_CODE producer; RI consumer pending | 12x20ms bounded PCM fanout, separate 32x20ms local AAC ingress, independent IO capture read, no sequence allocation for deliberate pre-consent/no-subscriber omissions, per-collector same-generation/epoch gaps, stale and encoder-overrun diagnostics. Original 60ms stall lost sequence 2; repaired regression delivers all five. RI must tolerate bounded observed gaps without terminating ordinary session, keep real wire epoch checks, and keep heavy work off main. |
| R2-004 | FIXED_CODE candidate / DEVICE_PENDING | All producer-error paths attempt bounded drain and mux stop if camera and mic cleanup confirmed. Track counters advance only after successful writes. Original end, captureIssue, finalizationIssue and completedFile are independent; a validated prefix can be returned on FAILED. Real synthetic MP4 file-system regressions cover EOS failure, collision, stop/validation failure. MediaExtractor first/sync/tail checks are not full decode; test APK built, actual Android execution required. Unconfirmed ownership retains private artifact and fails closed. |
| R2-006 | RISK_MITIGATED / DEVICE_PENDING | Hardware sample clock follows measured drift at <=1000ppm bounded slew; large discontinuity and backwards frame-position diagnostics. Separate conservative acquisition time from encoder PTS, partial reads cannot cross epoch. 90,000 frames at +100ppm tested; baseline 179998us drift. HAL backlog is observed frame-position difference, not proof of lost samples; queue overflow is explicit and salvages/stops rather than overwriting. |
| R2-011 | RISK_MITIGATED / DEVICE_PENDING | Effective recording duration <=30min, hard 3GiB accepted sample payload before writes, margin below 4GiB writer boundary. No rollover, no >4GiB capability claim. DURATION_LIMIT + fileSizeLimitReached distinguishes cap. AI-only configured duration unchanged. |
| R2-013 | FIXED_CODE engine / RM startup + DEVICE_PENDING | Gate-protected scan before each new recording (and public recoverAbandonedPartials API for RM startup). App-private canonical directory only, age >=24h, 64 entries/8 files/2s between-file scan budget. Remove only incomplete BMFF orphans, retain unknowns, move extractor-readable finalized orphan to non-exported .mp4.recovered. No general .mp4 deletion, no replacing destination, no active owner race. Orphan count in state; retained recovery files need explicit operator management, not automatic destruction. |
| R2-014 | FIXED_CODE engine / RM UI pending | Explicit request.recordAudio/aiImages/aiPcm fixed surfaces and source selection: local A/V only (false,false) MIC without communication effects; AI-ready explicit uses communication source, fallback MIC, no external grant by configuration. AI image watchdog only relevant for AI-only or actual image epoch. RM must replace aiImages=audio, aiPcm=audio in its composition and disclose fixed track layout. |
| R2-028 | RISK_MITIGATED / DEVICE_PENDING | Device/session callbacks on separate HandlerThread, high-rate capture progress on bounded 32-task executor with observed rejection count, image conversion already owned by separate image worker. Confirm close before releasing surfaces; unconfirmed cleanup retains ownership. Host executor stall and saturation regression; real Camera2/main-stall test pending. |
| R2-029 | FIXED_CODE / DEVICE_PENDING | Production AudioRecord source loop tolerates per-source builder/config/start failures only within approved sources; security/revocation/uncertain cleanup stop rather than fallback. Camera open/config failure retains actual error instead of revoke, even if concurrent denial. Host fault injection exercises production helpers; real AudioRecord/Camera2 acceptance pending. |
| R2-032 | RISK_MITIGATED / DEVICE_PENDING | Baseline reproduction source + actual trace; 14 new regressions, real FFmpeg AVC/AAC fixture and real filesystem operations; separate diagnostic Android test APK with actual MediaCodec/Muxer/EGL/Extractor and full synthetic track decode after injected EOS failure and rename collision. No ADB or device test executed. RM full integrated clean Linux CI remains mandatory. |

## Contracts for RM and RI

Existing constructor parameters/ports and MediaEnd enum retained; MediaState additions are trailing defaults.
- RM: for local A/V pass recordAudio=true, aiImages=false, aiPcm=false; for user-selected AI-ready mode choose surfaces/voice explicitly. Preconfigure is NOT consent. Do not change sources/tracks silently mid-recording. UI disclose effectiveDurationMillis (30m for recording) and fileSizeLimitReached.
- RM: recoverAbandonedPartials(directory): RecoveryResult? must run off main before reservation or safe idle startup, null means no scan/ownership denied. The engine also runs recovery under camera ownership before a new recording. Result contains recovered/removed/retained counts; .recovered is private, not lastFile/export. Existing removeAbandonedPartials returns removed+recovered for compatibility.
- RM: exact capture completion can contain completedFile despite phase FAILED; show original captureIssue and finalizationIssue separately from saved-prefix indication; never export partial/recovered names implicitly. On cleanup-unconfirmed preserve original captureIssue, do not reset owners.
- RI: MediaPcm fields unchanged. Same-generation + same-epoch delivered sequence gaps are actual lost candidate frames; across epochs reset counters; deliberate omissions don't consume sequence. pcmOmittedFrames, pcmStaleFrames, pcmDeliveryGapFrames (sum of observed per-consumer gaps, not exact global loss), pcmEncoderOverruns, audioClockDiscontinuities, audioMaxObservedBacklogSamples available. A fresh chunk must have a single approval epoch across partial reads. Keep canSend at actual network submission, no stale replay or fabricated PCM.

## Repro and test commands

See evidence/r2/R2BaselineReproTest.kt.txt (copy to detached base hardware test source), baseline-and-fixture.txt.
Synthetic MP4 fixture: ffmpeg -f lavfi -i color=c=blue:s=64x64:r=10 -f lavfi -i sine=frequency=440:sample_rate=16000 -t 0.6 -c:v libx264 -pix_fmt yuv420p -c:a aac -b:a 32k av.mp4
No recorded private data or keys.
Windows Gradle 9.6.0 / JDK17 / SDK36; sanitized PATH in process only.
Test: gradle --offline --no-daemon testDebugUnitTest :hardware:assembleDebugAndroidTest :app:compileDebugKotlin --continue
Targeted test: :hardware:testDebugUnitTest --tests '*R2MediaRegressionTest'.
Android diagnostic APK: :hardware:assembleDebugAndroidTest; runner io.github.superl3.aurahud.hardware.R2MediaInstrumentation. Use APK manifest package/runner and pinned hash in approved S7 lease. Do not run on production device outside that lease. Tests synthetic only, no camera/mic/network, no real private media.

## Remaining acceptance gates

1. RM/RI own call-site changes above. Re-review grant revocation/optional mic restart and saved prefix UX together on integrated source.
2. Clean Linux CI with all modules + APKs, then targeted independent review. Old or local CI cannot certify integrated build. Final exact branch SHA and remote CI status tracked in this lane PR.
3. S7 API34: actual codec/muxer diagnostic and ffprobe/decode after 10s camera disconnect / AudioRecord dead-object / encoder fault; verify rename failure retains private partial, original error, no invalid export. 30min A/V + AI drift and gaps, actual HAL backlog/overruns; 500ms AAC stall, camera main-thread stall, source fallback and permission revocation. Record 30min duration cap, decode tail and measure file size (do not run 80min on unsupported profile). Force-stop with aged orphan, startup recovery, no deletion of current/valid file. Verify local-only microphone source and no AI surface/transmission; explicit AI-ready path.
4. Bounds are coroutine polling/queue/scan budgets, not proof that a stuck vendor JNI call can be preempted. On uncertainty hold camera/mic lease and private partial. MediaExtractor structural/readability checks need real Android decode proof. Unknown or recoverable retained files must be surfaced/managed with operator approval; scan cap may require repeated idle scans. No S7 PASS or merge requested from RP alone.


## Exact source host result (866cbc6e22083479bbb9dfedd3b2ca1d22f4ede0)

Final host command above: 294 tests, 293 PASS, 1 FAIL, 0 skipped. Hardware 77/77 (14 new), app 29/29, other modules except wireless-bridge PASS. Android diagnostic APK assembled and app Kotlin compiled. Diagnostic APK SHA256: 979d374a4a0b53157080397445f7a433c80f3599aa7c6d94217788c0ff261315 (not installed or executed).
The failing test is wireless-bridge SocksRelayTest.refusedEgressIsDistinguishedFromAuthentication: java.net.SocketException: Connection reset, same test family documented in the original Windows audit. Not attributed exclusively to Windows without Linux evidence; no bridge code or tests changed. Full host result is FAIL, not green. CI exact head pending at commit; see PR Actions status.

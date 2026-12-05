# S7 queue-coordinated resume checkpoint ? 2026-12-05 20:39 KST

Status: VERIFIED_READ_ONLY / DEVICE_SCENARIO_LEASE_REQUIRED
M3 reference: e1040eacee5c07b743093935f45c59c082251ad7, PR #22.
Current installed candidate: N9, b3b9ea9c8a8bfd90b7179ecbc093ef1b6469eb0f.
Puck version 0.4.8-n9-candidate, API34.
Phone Galaxy S25 Edge (SM-S937N), API37 (previously established).

## Queue and ownership
Shubi queue stats available. All ADB commands used direct adb shell/adb devices
via start_process or sequential shubi_command_batch, explicit transport IDs,
and observed completion. No parallel ADB, no nested Python ADB, no hidden
long-running ADB script, no device control or application change.
Read-only lane metrics do not establish a multi-step exclusive device lease.
N is still developing and NConnectionActivity was foreground at both checks.
No APK replacement, activity launch, key injection, permission change,
network alteration, recording start/stop or provider call. Other worktrees
were inspected read-only; no edits. The device-control lane was not stress
tested because doing so would interfere with N.

## Exact installed candidate and storage verification
Local N9 build and installed Puck SHA256:
623132a466592cf770f6069f0d4f591259616f6da9c601435bf9e272b6cebb17
Phone SHA256:
772e2b78d0158ec9c0e0327974e4208cc413fbbece6b6cca900432e958abd017
Both match N9 retained artifacts. Git ancestry check confirms M3 is an
ancestor. Compared core-contract, hardware, feature-assistant, utility,
hud-renderer, system-control and ProcessMedia, MediaCaptureService,
M3RealtimeSession, PuckRealtimePorts, HudActivity, M3ControlsPanel:
no source diff in these paths. ControlsActivity and manifest do differ.
N9 retained APK manifest MediaCaptureService exported=false, type 0xc0
(camera|microphone), both typed FGS permissions and POST_NOTIFICATIONS.
Puck runtime camera, mic, notification, head, hand permissions granted.
No running app MediaCaptureService observed.
Previously approved M3 camera-only test file in private storage:
Aura-76058b5f-f920-42e8-b3b6-340f35cc55d8.mp4
SHA256 d0344384612ae8d54cb23aa3028a6dedcb62c1f3f2302ed339cce0e28fc333f8
matches original test proof. No file bytes copied. Current .partial count
zero; cannot establish why prior orphan is absent or certify cleanup.
An initial read-only shell quote error was corrected by listing/counting
names locally. No delete operation.
Wake Awake; battery 83%, battery 35.0 C, USB powered; thermal status 1,
data available 149G. No sustained workload/battery drain claim.

## Existing and remaining S7 evidence
S7-M3-REAL-CAMERA-SMOKE-01.md: M3 exact SHA, 1080p H.264 311 decoded frames,
10.365189 seconds, nominal 30 fps, max frame PTS gap 40.011 ms, no mic,
normal keyboard stop/finalization and resource release DEVICE_VERIFIED.
S7-M3-LONG-DURATION-HOLD-01.md: previous long test stopped because
candidate changed to N. Do not count as failed camera or sustained pass.
M3 prior optical/gesture and keyboard evidence remains scoped to its APK.
PR #24 product UI b46ac0afd0df298b0f5361088482f92d3ef3e2f9 is a separate
draft; not present in N9 installed version. Do not silently merge or swap.
Local process OPENAI_API_KEY is not configured; no approved live HTTPS
gateway credential/endpoint established for S7. No external API call.
N handoff reports separate networking probes; not S7 AI/media proof.

## Next scenario (one explicit shared-device interval)
1. N releases device foreground and install/connection mutation for the
   selected scenario. Agree exact candidate (prefer N9 or newer pinned
   integrated build after verifying its installed hashes). Do not overwrite
   N while it is active. Confirm nonprivate test target before capture.
2. Use direct ADB commands through Shubi sequential queue. Recheck identity,
   installed hash, awake/foreground and service state before each mutation;
   after candidate or focus changes abort and re-observe, never blind retry.
   Do not run old S7-VideoDurationTrial.ps1 directly: its transport, SHA and
   nested ADB loops are stale and do not respect the new queue boundary.
3. Camera-only 5 minutes, HUD show/hide while recording, verified normal
   stop via focused button or notification; sample thermal/battery/FGS/file
   growth via queued read-only commands. Stop on serious thermal status or
   device/candidate conflict. Only then attempt 30 minutes. Decode just the
   newly approved test file, check hash, PTS, actual stream, no private content
   in evidence. No blind force-stop of another session's capture.
4. Repeat with consented microphone, verify A/V tracks and drift, actual
   speaker and echo; separately approve external AI gateway and test shared
   camera/PCM, end AI while local recording continues. Verify N authenticated
   relay, synthetic notifications and finalized recording transfer separately.
5. Natural gesture/product UI and V2 readback/reversible changes last,
   E4 disabled unless genuinely connected. Actual wearer readability/volume
   confirmation required. No main merge; no blanket device PASS.

Blockers: N's active use of the same physical device and no agreed full
scenario lease; controlled scene readiness for new recording not established
at this checkpoint; real gateway setup remains unverified. Queue serialization
alone cannot make a multi-command recording or UI flow exclusive.

# M3-FINAL ? integrated candidate / S7 handoff

Date: 2026-12-05 (KST)
Status: CODE_INTEGRATED / LOCAL_AND_REMOTE_CI_VERIFIED / DEVICE_ACCEPTANCE_PENDING
Repository: Superl3/Aura_HUD
Target: integration/m3-ai-media
Candidate code SHA: e1040eacee5c07b743093935f45c59c082251ad7
Review: https://github.com/Superl3/Aura_HUD/pull/22 (draft; no merge)
Base SHA: 4b8019419dc2c947ae84d814ec0f2ed063aea270

## 1. Pinned inputs

| PR | Scope | Exact head |
| --- | --- | --- |
| #19 | P shared media | 359874ca193b523fb54753883773c4e5100af272 |
| #16 | I realtime AI | d8dd77962327dbb8771cec57552cf5bbd930bfc0 |
| #18 | E3 phone gateway | a61c98c3f85fc9b12eeef71a1e10cb3e6df838d1 |
| #15 | U natural UX | a0a996682d9168e5a601ede93b5f181eaaa7c40d |
| #20 | X OpenXR | c35e2cf19af012e93656d315651e0b1cef11f3ae |
| #21 | V2 system control | c06bf4519a5037c0249631854ae374ae9197694c |

All six exact commits merged without conflict in a new isolated M3 worktree.
Intermediate merge: 4a91cba. Actual composition commit: e1040ea.
120 changed files relative to BASE, +11,342/-247 lines; integration-only commit
21 files, +1,287/-56. No other developer worktree changed; dirty local palm UX excluded.
Main remains 3ced939706acd3290df41852f1654d7c6235e115.
No Puck/phone installation, device setting change, recording, or actual API call by M3.

## 2. Authoritative integration contracts and ownership

- core-contract/MediaContract.kt: MediaGrantLedger has a single reserved
  capture token, a monotonically increasing external consent epoch, scoped
  revoke/stop/finish. Local recording authorization and external image/PCM
  authorization are separate; stale identity cannot affect a replacement run.
  P's MediaAuthorization is now a compatibility alias, not a second authority.
- app/ProcessMedia.kt is the process composition root for one PuckMediaEngine.
  P's existing camera gate protects Camera2. ProcessResources.microphone is
  the common arbiter for PCM and legacy speech recognition. Recording and AI
  use the same P producer; no second camera/mic acquisition for AI.
  P owns encoder/YUV/AudioRecord cleanup; M reserves its token until completion.
- MediaCaptureService is nonexported, nonsticky, with camera/microphone FGS
  types and the corresponding permissions, runtime camera/mic permission and
  explicit notification-permission/channel gates. Service promotion precedes
  engine start. The local notification has an identity-scoped stop action.
  Revocation invalidates the ledger before cleanup. Local recording survives
  HUD hide/activity replacement; AI stops on HUD owner/lifecycle loss.
  No automatic capture, restart, or reconnect. Android FGS timing, system
  process death, background eligibility and runtime permission revoke during
  a live capture are still S7 tests, not certified by JVM/manifest gates.
- Local reality camera recording uses P's MediaCodec/MP4 path, no XR screenshot
  substitution. Video-only does not acquire a mic/AI image surface.
  The A/V AI-ready option reserves a shared YUV surface. To use concurrent
  camera AI start AI-ready local recording first, then approve AI separately.
  Fixed surfaces prohibit silently changing a silent recording or adding a
  recording track to an already running AI-only capture.
- PuckRealtimePorts: P's JPEG is delivered without re-encoding; verify bounds,
  generation, modality consent, frame age and actual P send eligibility.
  PCM is mono 16 kHz, resampled by I to Realtime's 24 kHz, reject sequence gap.
  Bounded playback chunks/queue feed P's AudioTrack/focus owner; on cancellation
  wait for actual cleanup and use observed Android playback-head samples, not
  queued/written duration. Release uncertainty fails closed. AEC/NS availability
  does not establish efficacy. Candidate intentionally uses half-duplex,
  with explicit interrupt; full-duplex acoustic barge-in is not certified.
- M3RealtimeSession is a process-scoped AI owner through cleanup. HTTPS
  Gateway one-use ticket then WSS, explicit direct path or separately approved
  E3 relay bound to authenticated peer generation. Relay and TLS have no
  automatic fallback, retries or redirects. Credentials are entered in local
  controls, not saved to disk, embedded in APK, or logged. The Gateway operator
  must deploy a trusted HTTPS endpoint with server-side provider key.
  No ChatGPT account password/API key is requested in this UI.
  Real account/model availability, API costs, TLS/network, voice and actual
  acoustic behavior remain unverified. Existing Gemini/speech fallback retained.
- LiveComposition retains utility/assistant lease ownership and Native renderer.
  AI is explicitly opened with a fixed 120-second HUD deadline. Stream updates,
  feedback and manual selection do not extend it. Wrist menu cannot steal AI
  ownership. Late updates rejected. Time/battery read only; private notification
  and memo excerpts and memo mutations require a short local confirmation and
  current generation, source and owner checks. Teleprompter show/record stop
  have local approval and end relevant AI ownership; record start while AI
  is active and teleprompter next/prev while AI owns HUD deliberately denied.
  No arbitrary shell, intent, permission or V2 command tool. S7 must verify
  confirmation text legibility, user understanding and revalidation on device.
- X/U additive same-frame FullHandTrackingSink -> NaturalTrackingSink bridge
  uses full tracked joints for opt-in trial only; one Native OpenXR session.
  Legacy base/S6 paths remain compatible, Managed explicit alternative.
  Natural gestures not promoted to default because product accuracy and
  conflict behavior are not yet wearer-tested. No fabricated eye/forearm
  capability. Renderer status comes from media/AI/connection state, including
  recent transport acceptance (TX is not a remote delivery ACK), actual
  recording state and actual player state; prepared/unknown/error distinct.
- E3: both Puck and Phone apps built together; explicit authenticated pairing,
  relay approval by phone, bounded one-shot file transfer with checksum/ACK.
  Local finalized file only; export uses Android document picker. No silent
  transfer of recordings. S7 must use matching builds, not an old companion.
- V2: actual AndroidSystemControl / SystemControlController attached to local
  controls with foreground, command-specific authorization. Query volume,
  brightness and thermal state, explicit bounded index writes, standard
  own-package WRITE_SETTINGS management Intent, approved app launch.
  No V2 actions via AI. No executor/service instance supplied to
  AndroidAccessibilitySystemActions until E4 live authorization exists.
  Launcher/quick settings/recenter therefore conditional, not active;
  dimming and panel arrangement NOT_VERIFIED. Prior V2 ordinary app volume
  index 15->14->15 was observed; actual USB acoustics were not confirmed.
  Special-access brightness write and visual XR action success are not proven.
- Approved digital-screen / MediaProjection remains disabled. Camera and
  Native HUD contents are not misrepresented as approved screen capture.

## 3. Reproducible build and local evidence

Pinned Gradle 9.6.0, JDK 17, compile/target 36, Puck min 34, Phone min 28,
NDK 27.0.12077973, CMake 3.22.1. Standard default build and
-PauraM3NaturalTrial=true each ran all testDebugUnitTest, app:assembleDebug
and phone-companion:assembleDebug. Each: 249 tests, 0 failures/errors/skips.

| Module | Tests |
| --- | ---: |
| app | 29 |
| companion-transport | 29 |
| core-contract | 18 |
| feature-assistant | 27 |
| feature-utility | 31 |
| hardware | 63 |
| hud-renderer | 30 |
| phone-companion | 1 |
| system-control | 21 |
| Total | 249 |

Native C++17 mailbox/frame policy PASS (WSL Ubuntu-24.04, g++ with -Werror).
Gateway Python isolated venv, pinned aiohttp, 4/4 synthetic tests PASS.
Actual external provider API was not called. Both manifest checks PASS,
including typed nonexported capture service, permission set, no E4 service,
Native full-space unmanaged launcher, Managed alternative, Home Space
controls, SDK/package/native library gates and companion relay permissions.
The CI workflow now runs native/gateway tests, manifest checks and all JVM
modules, uploads separate default and explicit natural-trial artifacts.
Intermediate integration compile failed on cross-module nullable smartcast;
fixed and reran. WSL script initially failed due to Windows CRLF;
same test compiled directly using g++. Natural build evidence collection
initially lacked python on sanitized Gradle PATH; re-collected separately
and rehashed all three preserved APKs. These are resolved build-tool issues.

## 4. Exact artifact identity for S7

CODE_SHA=e1040eacee5c07b743093935f45c59c082251ad7
Local retained artifact directory on the shared Windows machine:
D:\AuraHUD-M3-20261205-local-evidence\e1040eacee5c07b743093935f45c59c082251ad7

| Relative file | Bytes | Local SHA256 |
| --- | ---: | --- |
| default/AuraHUD-puck-default.apk | 57425845 | 2505ddc0134fdfc1f1887b69f18d040923ae1880cc1277581ad6ec378800f8dc |
| natural-trial/AuraHUD-puck-natural-trial.apk | 57425857 | 140c3ce16e6aee59df8c2e0f0c681d78c31fc2c4431f2c8971779de24ba7d898 |
| default/AuraHUD-phone.apk | 7450185 | 8a0472d3a9f51922bfa60e9ea4a7f8623b0d9e805ec7c177a3a71379a966e5ff |

Each profile has integration-evidence.json; default also has packaged
puck-manifest.txt. These are local debug artifacts, not remote artifact hashes.
Remote Linux build / signing may produce different bytes. Never compare
different signing/build artifacts as if identical. S7 must verify the
specific artifact and installed APK, and preserve app data. If signatures
differ, do not uninstall or clear data; request a compatible build.
Use matching phone package on separately identified phone only.

Remote CI: push https://github.com/Superl3/Aura_HUD/actions/runs/47488345900
and PR https://github.com/Superl3/Aura_HUD/actions/runs/47488399714.
Both exact candidate runs completed SUCCESS. The push artifacts were downloaded
and their actual SHA256 verified against build-info and integration evidence.
Push run is the exact code SHA; PR run may build GitHub's synthetic merge SHA.
For remote artifacts use CI's build-info.txt and integration-evidence.json
rather than local hashes. A documentation-only report follow-up is not a
replacement APK source SHA.

## 5. S7 execution gate and stop conditions

Read this report, P/I/E3/U/X/V2 handoffs and stock evidence, including
system-control/V2-HANDOFF.md and evidence/stock-device/v/V2-STOCK-CONTROL.md.
S7 earlier baseline had 4b80194, old APK hash db38b531...; it is not M3.
Its baseline permission/connectivity observations and wearer navigation do
not certify M3. Existing phone connection absent, actual device awake state
and device reservation must be checked. Preserve existing user data and
permissions where appropriate. Only test with explicit approval and synthetic
scene/speech/messages; no raw private captures/credentials in evidence.

1. Record exact source and APK hashes, package/version, device/API,
   signing compatibility and provenance; use local exact candidate if CI
   still pending only as explicitly labeled local trial. Prefer successful
   CI or same-signed local build with verified source provenance.
   Verify both apps, no second Native/Managed XR owner, wearer confirms
   readability and calibration. Compare baseline vs candidate. Test natural
   trial separately; fallback default/keyboard, no automatic promotion.
2. With camera/mic/notification approval, video-only recording then A/V
   AI-ready, stop and decode finalized MP4. 5-minute then 30-minute capture;
   measure actual profile, sensor FOV/crop vs rendered HUD, timestamps,
   drops, A/V drift, size, thermal/battery. Hide HUD/return and verify
   recording persists; stop via notification, no automatic restart.
3. Configure operator-approved HTTPS Gateway and separate test credentials,
   provider key server-side. Start voice-only and camera AI individually;
   verify image response and actual audible output on Aura. Korean/English,
   bounded session, half-duplex and manual interrupt. No full-duplex claim
   without measured echo/latency. Verify direct and separately armed phone
   relay; no implicit fallback, no use of stale epoch.
4. While local A/V AI-ready MP4 continues, separately approve AI camera/PCM;
   validate shared producer, fresh frames, audio continuity and stop only
   AI while recording continues. Revoke image/PCM consent by ending that
   AI session; start new approved mode/epoch, no stale payload. Exercise
   recognizer/system microphone contention, cancellation, network disconnect,
   permission revoke, sleep/wake/focus changes, service stop/notification
   channel disable, cleanup and rapid stop/start. Report live FGS behavior.
   Wi-Fi-only ADB requires an independent recovery route before disconnect.
5. Verify tool confirmation exact visible preview, stale notification/owner
   rejection, memo guarded write with test text, cancellation and denied
   tool routes. Verify E3 authenticated synthetic notification and file
   SHA256 transfer with explicit phone approval. No private message upload.
6. V2 local readback, approved reversible volume change and restore, actual
   Aura output measured separately, special-access brightness only with
   explicit approval and restore. No E4 launcher/quick settings/recenter
   exercise through product path until E4 service is actually connected and
   authorized; no test-only UiAutomation shortcut. Dimming/panel unavailable.
7. Report per item DEVICE_VERIFIED/PARTIAL/NOT_TESTED/BLOCKED/FAIL with exact
   evidence, no blanket PASS. Report regressions to M3 for correction.
   No release or main merge before device acceptance.

## 6. Residual release blockers / decisions

This is production-path composition, not a certified product release.
Sustained Camera2 FOV/encoder concurrency, acoustic routes/AEC, actual
OpenAI model/session and authenticated relay, FGS lifetime on Puck, natural
gesture conflict behavior, permission/recovery and notification display
remain device acceptance gates. E4 live service and digital-screen capture
are intentionally not wired. Half-duplex is a conservative design choice
pending acoustic verification; AI-only cannot be retrofitted into a recording
and silent recording cannot silently acquire mic. No background provider
reconnect. External epochs are revoked together on AI exit, then a new
modality-specific session must be explicitly approved. Network send acceptance
is not delivery acknowledgment. Source/CI/manifest tests do not establish
physical output. No real-device proof invented.

M3 remains draft PR #22 until these gates are reviewed; main and integration
target unchanged. Independent Pro audit is appropriate after S7 evidence and
before release, especially FGS race/ownership, privacy and tool authorization.


## 7. Final remote CI and signing confirmation

Observed both code-SHA runs completed SUCCESS:
- Push: 47488345900, source e1040eacee5c07b743093935f45c59c082251ad7.
- PR: 47488399714, head e1040eacee5c07b743093935f45c59c082251ad7.
- Downloaded push evidence independently reports 249 tests, 0 failures, errors
  or skips, and exact source SHA / run ID. Native and synthetic Gateway
  workflow steps passed. All three push APKs downloaded and rehashed.

| Push artifact ID | APK | Bytes | Verified SHA256 |
| --- | --- | ---: | --- |
| 15919780846 | Puck default | 57425845 | f7324be72e17d2a03235d83f508a7d00e54b6da6bfd6b10d7ddba36ba2267d3e |
| 15919257001 | Puck natural trial | 57425857 | bd2df4f7394f09d3038caac7a14246d803f4fce204e62646985fb852756d92fd |
| 15919795869 | Phone | 7336065 | 68c052d2e69ab01ced366a86a8e19d423c369d81eab9b573505f9c34fcb8e1a1 |

Evidence artifact ID 15919491547. Unit tests artifact ID 15919256957.
Artifacts listed on https://github.com/Superl3/Aura_HUD/actions/runs/47488345900.
Downloaded copies reside under the retained local directory's
ci-47488345900 subdirectory. Use exact artifact path/hash, not only filename.

Verified using apksigner 36.0.0:
- All three local M3 APK signer certificate SHA256:
  dee8e80a12db624063c399a96536bfde366ec0211c51d824479f480e2f38d678
- Retained S6 APK with previously device-matched db38b531... SHA256 has
  the same signer. Thus local M3 Puck is the correct replacement candidate
  for that S6 install, subject to S7 rechecking the installed identity.
- All three downloaded CI APK signer certificate SHA256:
  8a4ecaa347733231dd222116901985220b12644b9732a4a7be6ee330cb62bd87
  This differs from local S6. DO NOT replace by uninstalling/clearing data
  to resolve CI signing mismatch. Local APKs are separately built from
  the same successful candidate code SHA, with exact local hashes above.

S7 handoff: choose default local Puck APK first, then local natural-trial APK
for explicit gesture comparison. Pair with exact local Phone APK only if
phone identity and existing signer are compatible. Validate installed hash.
No device change by M3. All new integrated physical outcomes remain pending.

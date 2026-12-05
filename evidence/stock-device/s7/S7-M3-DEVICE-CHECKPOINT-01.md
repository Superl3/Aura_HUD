# S7 M3 device checkpoint — HOLD

Device trial: 2026-12-05 KST. Puck-A axrpuck API34 and Galaxy-A psq API37 separately identified. Two Puck ADB transports matched serial and boot ID. Hardware identifiers/IPs omitted.
M3 candidate code e1040eacee5c07b743093935f45c59c082251ad7; documentation HEAD 583ea5e71083e3068ed7a7daea88a2a9a99e661a; draft PR22; integration target remains 4b8019419dc2c947ae84d814ec0f2ed063aea270.
Installed Puck 0.3.0-m3-candidate SHA256 2505ddc0134fdfc1f1887b69f18d040923ae1880cc1277581ad6ec378800f8dc.
Installed phone 0.1.0-companion SHA256 8a0472d3a9f51922bfa60e9ea4a7f8623b0d9e805ec7c177a3a71379a966e5ff.
Both match retained default local APKs and integration-evidence.json (source and 249 tests). Installed before this S7 trial; no replacement by S7.
CI push 47488345900 and PR 47488399714 SUCCESS recorded in M3 handoff. Rehashed downloaded CI APKs: Puck f7324be72e17d2a03235d83f508a7d00e54b6da6bfd6b10d7ddba36ba2267d3e artifact 15919780846; phone 68c052d2e69ab01ced366a86a8e19d423c369d81eab9b573505f9c34fcb8e1a1 artifact 15919795869; natural trial bd2df4f7394f09d3038caac7a14246d803f4fce204e62646985fb852756d92fd artifact 15919257001. CI signer differs per handoff; preserve existing same-source local artifacts. No formal inter-session device reservation confirmed; operated only on identified devices, no live capture found.

## DEVICE_VERIFIED
- Two matching installed APKs and source manifest.
- Actual ControlsActivity accessibility tree (ephemeral UI dump removed; encoding parser initially failed, corrected with UTF8/base64; no raw hierarchy retained in report).
- Video-only button tapped with CAMERA=false and POST_NOTIFICATIONS=false, MIC=true: actual permission-required label matched; no MediaCaptureService running. Combined gate only, not independent failure tests.
- Explicitly approved camera and notification permissions granted through adb pm grant; microphone already granted. No service auto-start.
- Actual video-only consent dialog title and camera-only/no-mic/no-upload wording verified. Cancel tapped. No capture started.
- Cold launch after app force-stop, without clearing data or active capture: Android reported 340ms total/343ms wait. MainActivity full-space unmanaged resumed. Android XR 1.0.0; blend selected 2; head=1 hand=1; session state 1,2,3,4,5; selected GL format 0x8058; 4-image 1024x512 swapchain.
- After SPACE input, actual layer submission; XR_PERF at 16:04:44.890, 16:04:49.056, 16:04:53.223 each frames=300 layers=300 skipped=0 focused=300 period_us=13888; track_us=577,568,566; end_us=325,322,322. Average track 0.570ms. Runtime period corresponds to approx 72Hz; not an optical or camera-drop measurement.
- Phone companion foreground launch after normal keyguard state became unlocked. Actual UI: disconnected, no saved pairing, notification access inactive, no auxiliary approval, Android-validated internet. No unlock bypass.
## Remaining
PARTIAL: native optical HUD/readability; physical gestures not enabled in default build; natural-trial APK not installed. Memo button navigation attempted but no verified activity transition. Teleprompter content not tested. Phone pairing button attempted, no fresh AH1 offer confirmed, no credential transferred; cause not established. No forgetting existing Puck pairing, no notification listener enablement.
NOT_TESTED: actual video-only/A-V recording, 5/30min, FOV, playback; scene not confirmed as synthetic/approved. Do not record private surrounding scene. Korean/English speech/audio, AI gateway (operator HTTPS endpoint/access credential unavailable to S7), actual external model, barge-in/shared capture/tool calling, Gemini coexistence, live permission revoke/FGS stop and network disconnect. Network is Wi-Fi ADB; independent recovery route not verified. Digital screen disabled in candidate.
PARTIAL: baseline temperature 36.0 C, 100% battery, thermal status 2; not workload thermal measurement. No battery drain rate, camera drops, A/V drift, AI response latency measured.
Final observation: camera/mic/notification granted per approval; capture service absent; phone listener off. No private image/audio/message/credential contents saved or transmitted. No source changes, no main merge, no APK swap. Evidence checkpoint not full device acceptance.
Next: wearer confirm test target orientation and HUD visibility; video-only short smoke test, then 5/30min controlled recordings, finalization and decode; pair with verified phone UI/offer; prepare real operator gateway.

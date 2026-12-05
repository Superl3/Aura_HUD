# S7 device validation — baseline checkpoint (HOLD)

Device: Puck-A (serial and boot-ID matched across two ADB transports; identifiers omitted)
Android API 34; product axros; device axrpuck; build UXP4.261012.001.O5 / 16646113.
User explicitly approved APK replacement with data preserved, camera and microphone, local test recordings, OpenAI/Gemini test API calls, synthetic phone notifications, temporary permission/network/sleep recovery.

## Provenance
Installed package io.github.superl3.aurahud
Version 0.2.0-m1-candidate-s6-gestures
Source SHA 4b8019419dc2c947ae84d814ec0f2ed063aea270 (local build manifest).
APK SHA256 db38b5311a39263235398d2fe2c85549d13f5b7b57fe022901ef435df34f5310
Device SHA matches retained local S6 APK and its integration-evidence.json. Rechecked after tests.
Local build evidence: 162 unit tests, zero failures/errors/skips, run_id null; not CI artifact identity.
M3 integrated SHA/CI artifact: not available at last remote check; branch still initial BASE_SHA.
No developer worktree modification or APK replacement performed. Dirty palm UX excluded.
No formal cross-session device lease confirmed; operations confined to identified Puck and existing AuraHUD package.

## Observations
| Check | Verdict | Evidence |
|---|---|---|
| Device and APK identity | DEVICE_VERIFIED | Matching serial and boot ID; SHA256 above |
| Camera permission grant/revoke | DEVICE_VERIFIED | false -> true -> false; process 5504 terminated at revoke |
| Mic permission revoke/restore | DEVICE_VERIFIED | true -> false -> true, while app process already absent |
| Cold launch after restore | DEVICE_VERIFIED | am start -W Status ok, LaunchState COLD, TotalTime 395ms, WaitTime 397ms, PID 13377 |
| Physical HUD restoration | PARTIAL | ResumedActivity MainActivity Full Space unmanaged; wakefulness remained Asleep |
| F1 Controls navigation | PARTIAL | input exit=0; ControlsActivity not resumed; Asleep |
| OpenAI endpoint reachability (shell) | DEVICE_VERIFIED | unauthenticated GET /v1/models; HTTP 401, TLS verify 0, 0.545944s, exit 0 |
| Gemini endpoint reachability (shell) | DEVICE_VERIFIED | unauthenticated GET /v1beta/models; HTTP 403, TLS verify 0, 0.294036s, exit 0 |
| RecognitionService registration | PARTIAL | GoogleTTSRecognitionService resolves |
| Stock assistant entrypoint | PARTIAL | GoogleAppVoiceAssistEntrypoint resolves |
| Memo and teleprompter | NOT_TESTED | Need visible app and test text, avoid overwriting personal memo |
| Phone pairing and notification sync | BLOCKED | Phone ADB not connected |
| Korean and English speech | NOT_TESTED | Physical user utterance and visible result required |
| Baseline Gemini request/coexistence | NOT_TESTED | Provider credential and interactive foreground needed |
| Recording/FOV/5min/30min playback | BLOCKED | M3 integrated candidate absent |
| Visual AI/voice/barge-in/concurrent capture/tool calling | BLOCKED | M3 integrated candidate absent |
| Active capture permission revoke / sleep / network recovery | NOT_TESTED | No active media session; ADB is Wi-Fi-only; no independent recovery route |
| Battery/thermal | PARTIAL | 86%, battery temp 32.0 C, thermal status 0; no workload applied |

HTTPS tests did not authenticate, transmit image/audio/text content, or measure AI response latency. First curl formatting attempt was corrected and repeated; clean results above.
Wake key and F1 attempted; device remained Asleep. No bypass of sleep or proximity controls.
Camera permission false and mic true restored; installed APK SHA unchanged.
No raw image, audio, personal memo, message, credential, serial or IP stored.
No main merge or release.

Next: wearer wakes Puck, confirms HUD and prepares synthetic text/speech. Connect phone separately and confirm test-only notification path. Obtain exact M3 integration head + successful CI artifact/checksum before replacing baseline. Record actual workloads with monotonic timestamps, artifact hashes, frame/thermal/battery/network counters, and wearer confirmation. Do not count baseline permission or shell connectivity checks as end-to-end AI/media verification.

Recorded at: 2026-12-05T11:54:52.3454093+09:00
Remote branch observation at save: 4b8019419dc2c947ae84d814ec0f2ed063aea270	refs/heads/integration/m3-ai-media

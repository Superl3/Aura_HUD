# S7 Stage 1 R4 - paired installation and non-capture acceptance

Production source: 6ca1f5d20e5a03a3d2efc33a10cc261bc775484e
Handoff base: efd4ab66e88863d40ad3866eacd07115b4f38e62
Branch: test/s7-final-r4. Exact production source unchanged.
Exact source CI push 47553467321 and PR 47553517995 PASS. Documentation-only head push 47554458080 and PR 47554462638 also PASS. Local test pair hashes rechecked against pair-evidence.json. Stage0 R4-01 DEVICE_VERIFIED previously; not repeated.

## Device and signer gate - PASS

Puck axrpuck API34 and Galaxy SM-S937N API37 identified in dedicated Shubi ADB queue. Prior Puck N12 foreground NConnectionActivity, AUH3 CONNECTING / app-only Wi-Fi RECOVERY_PHONE_TIMEOUT / exact Wi-Fi not confirmed; no AuraHUD foreground capture or VPN service. Phone old BridgeService FGS active, no established Puck link observed. User continued Stage1; only normal paired package upgrade, no force-stop, uninstall, downgrade or data clear. Old bridge service stopped as a consequence of update, not rearmed automatically. No external network action.

Both installed signer SHA256 (public PM GET_SIGNING_CERTIFICATES) before and after matches historical test cert:
dee8e80a12db624063c399a96536bfde366ec0211c51d824479f480e2f38d678.
The initial package dump short signature was not treated as certificate proof. The prior protected APK pull limitation was not bypassed. New independent [public identity probe](../../../tools/s7/identity-probe/IdentityProbe.java) uses only PackageManager exact named packages and optional SHA256 of the public APK code file; no permissions, no UI, no camera/mic or network, no reading app data. It was installed separately on both devices and is retained for later identity checks. Probe APK 12,691 bytes SHA256 d8adbe3457065101f768123474e41f0e74ccab767bf22cd699dc199e0777967d. SDK-only build, exact historical local test certificate; not a release key. Raw instrumentation flag -r is necessary to expose result fields; first non-raw read returned only PASS. Both raw observations complete and instrumentation code -1.

| Role | Before versionCode / base APK SHA256 | After versionCode / base APK SHA256 |
|---|---|---|
| Puck | 13 / 95640f7e247b24d5698b57bc6aad988035bbedb688836eacca01f68157a54a6d | 16 / 1bd7c7a505c006292666fd4885f978447d94386e68005530be6226af20dade88 |
| Phone | 13 / f9f8cc326d97cf34ee20196af1bdbbaf9db4650d7a72df3337233537e06059f1 | 16 / 9eb97b867bab611e4c71f79e146ce78934eddd7c05db96ba09f8744f0ea14c28 |

Both after values match exact R4 local artifacts; splitCount=0. Puck install job 31eab352-f1e7-4781-bc20-160d768ad4fe exit0 Success. Phone install job 2aa2c4cc-080e-40c6-a29e-c08622378001 exit0 Success. Post-install identity jobs 9d3f0cea-d039-49e2-8de0-168b95fb4b3e and 1eeaadad-cd49-4432-9574-32cb80bd7c6e, complete success. Final phone and Puck service dumps both (nothing). No AUH3/4 mixed-version attempts. No new phone network group, VPN, notification synchronization or pairing attempted. Phone UI was not brought to foreground.

## Actual native launch, control transition and consent cancel

- Puck MainActivity cold start 345ms TotalTime / 347ms WaitTime; full-space-unmanaged, same process 24680; head/hand supported, blend2, swapchain4 images 1024x512. Hidden focused frames with zero layers and no uploads; runtime period 13,888us (~72Hz submission period, not measured optical frame rate).
- Space key caused actual layer upload (03:51:43.271, 171/300 layers, one upload). F1 opened Home Space ProductSections. Recording page successfully reached by observed UI bounds. Korean recording limit text rendered correctly.
- Camera-only button opens explicit local recording consent with no mic or external upload. Observed title and both buttons; chose CANCEL using observed bounds. Dialog dismissed, recording status OFF, no AuraHUD capture service. Did not grant permissions, approve capture, start camera or mic. No assertion about new file absence (private file listing not performed).
- Returned through menu -> HUD -> show dashboard. Same process resumes focus. 03:55:32.440, 03:55:36.607, 03:55:40.774 each 300/300 layers, 300/300 focused, skipped0, period13,888us, mean tracking 475/471/472us. 03:55:44.940 transitional layers5/300, then 03:55:49.107 and 03:55:53.273 hidden layers0/300, focus300/300. Actual runtime submission / idle hide confirmed. No optical/wearer perception claim. Final app service dump empty. No actual external provider request.
- The queue is scoped to a stable taskId AuraHUD-S7-R4-Stage1. Groups used observed revisions and checked completed jobs, no raw ADB or blind replay. Independent package probe and product installs are the only package changes. Temporary app UI XML dumps remain device-local; no raw UI trees or personal information stored in Git.

## Status and precise next gate

DEVICE_VERIFIED: exact paired identity/installation, native launch, actual frame submission on controls reentry and idle hiding, local camera-only consent cancellation.
PARTIAL: Stage1 overall. Real FGS recording start/normal stop and MP4 decode, camera/mic scene/FOV/acoustics, disabled channel/permission revoke and rapid restart, wearer's optical visibility/gestures remain NOT_TESTED. No claim of full S7 or release readiness. Need explicit approved private-free scene and local camera/microphone duration before actual capture. First camera-only 10-30s, then separate A/V short capture and exact decode. Do not repeat Stage0 or install again unless hashes/identity changed.
Stage2 AUH4 payload/reconnect and actual provider not tested; requires separately approved network, synthetic payload and operator gateway/model/cost. Stage3 5min/30min, Stage4 wearer/recovery remaining. S7 pair now installed, old phone relay no longer running. No main or production branch changes. No new broad audit required.

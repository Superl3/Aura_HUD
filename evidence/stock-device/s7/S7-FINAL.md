# S7 final physical acceptance ledger — 2026-12-06 KST (checkpoint, HOLD)

**HOLD / Stage 0 FAIL.** This is not final release acceptance. Tested once on Puck at approximately 02:04 KST; no rerun, production changes, permission grants, private camera/mic input, provider calls, or main changes.

## Provenance and scope

- Requested source: `17f776b297fac6e18f2d43c0e1e647ec5ec9af19` (integration/r3-integrated-review); production source `5e5187ba8d2031e26c054e39e7e1c7a5f7af2274`. The diff is README.md, S7.md and two audit documents; no production or build source change. Independent local checkout D:/AuraHUD-S7-Verification-20261206.
- Exact push [CI 47542779739](https://github.com/Superl3/Aura_HUD/actions/runs/47542779739) SUCCESS, job 145745364470: native tests, UTF-8, synthetic gateway, HEV gates/build/package, eight Linux repeat rounds, full unit/build, diagnostic and default/phone/natural artifact uploads all success. Diagnostic built but not executed in CI. Review of the integrated R3 fixes and operator-compatible paired signing not established.
- Host-built independent diagnostic at S7.md's pinned path: 47,838,201 bytes; SHA256 `885792cfb830cd44670892240e0e03a494f3bb60eb8ded03b17f4f69fb9f3374`, public cert SHA256 `dee8e80a12db624063c399a96536bfde366ec0211c51d824479f480e2f38d678`. Verified v2 APK signature, self-targeted instrumentation manifest, minSdk34/targetSdk36, no CAMERA/RECORD_AUDIO/INTERNET permissions. Installed diagnostic was pulled and hash and cert reverified byte-identical. This is the local artifact, not the separate CI artifact.
- Puck axrpuck API34, existing production version 0.4.11-n12-candidate, code 13, installed hash `95640f7e247b24d5698b57bc6aad988035bbedb688836eacca01f68157a54a6d`, installed cert matches the diagnostic cert above. Production hash unchanged after run, same NConnectionActivity foreground. No MediaCaptureService or active VPN observed in preflight; camera clients 2/3 system UID (not diagnostic), thermal status 1 before/after. Phone was not mutated or newly identity/signer verified.
- Operator approved proceeding after initial HOLD. Dedicated Shubi per-device task aura-s7-final-17f776b, queue idle at start, revision checked; install + runner identification + instrumentation in a single noninterleaved group, job d6ede874-9424-4262-aaf3-c6c771682a7c (6615 ms total). No competing managed queue operation observed during that group; queue does not prove external exclusivity. No other worktree edits.

## Stage 0 — R3-03 actual result

| Scenario | Classification | Evidence |
|---|---|---|
| Independent install and package/runner verification | DEVICE_VERIFIED | Installed bytes/cert verified |
| First synthetic actual EGL, hardware AVC and AAC encode, real MP4 muxer, save/rename | DEVICE_VERIFIED | 75 video, 23 audio frames, MOOV written, 24837-byte salvaged.mp4 present |
| First saved prefix strict Android diagnostic validation/decode | FAIL | Runner emitted FAIL R2-004: IllegalStateException: Check failed. ADB exit 0 is not a test pass |
| Host read and both track decode of exact retained synthetic file | PARTIAL | Matching file hash, ffprobe counted 75/23 frames; ffmpeg separate video/audio exit 0; video output DTS warning retained. Not Android decoder proof |
| Rename collision and unconfirmed camera/mic prefix cases | NOT_TESTED | Runner stopped at first case, only salvaged.mp4 existed |
| Synthetic cleanup | FAIL | Runner process killed on instrumentation finish; synthetic root and salvaged.mp4 remained. No diagnostic process observed afterward; actual codec release not independently established |
| Production APK unchanged | DEVICE_VERIFIED | Same installed SHA256 before/after |

See [normalized evidence](r3-03-01/evidence.json) and [runner/muxer excerpt](r3-03-01/runner.txt). Original synthetic file and full local metadata retained in D:/AuraHUD-S7-Verification-20261206/local-preflight (not committed). No private raw media, APKs, device serials, or credentials committed.

### Failure analysis (not a product-code repair)

`hardware/src/androidTest/kotlin/io/github/superl3/aurahud/hardware/R2MediaInstrumentation.kt:34-37`: first `record` returned a renamed salvaged.mp4; only this file exists. It shows that the production finalizer accepted its known-PTS validation (`Mp4Capture.kt:239`). The first subsequent check calls `inspectMp4(salvaged, true)` without explicit PTS spans. The runner catches Throwable and emits only class/message (no failing assertion line); exact failing assertion is not proven. No decoder creation in the retained filtered log.

`hardware/src/main/kotlin/io/github/superl3/aurahud/hardware/RecordingRecovery.kt:75-83` computes fallback tail from KEY_DURATION and requires a readable sample at tail minus 100000 us. The first AAC packet PTS 0.001313 s, last 2.593063 s, duration 2.704125 s imply final packet span 112375 us (12.375 ms beyond tolerance); the final PTS can therefore precede the required threshold. This is a strong candidate, not an observed Android extractor assertion; exact Android format/PTS values were not emitted. Synthetic PCM is 320 samples per 33-ms video iteration at 16 kHz; it is not real mic cadence. Investigate both the diagnostic's cadence and unknown-span recovery validation using actual extractor sample intervals, not a blanket tolerance relaxation or skipping tail verification. Do not publish or delete unverified partials.

`R2MediaInstrumentation.kt:54-58` calls finish(RESULT_...) before its finally root.deleteRecursively(). System log shows instrumentation finish killed the process; the synthetic directory and file remained. Correct cleanup ordering, verify cleanup and report specific failed stage/exception plus track format and tail samples; preserve failures. Rebuild new exact source and independently review before a new authorized diagnostic run. Product-code changes are outside this S7 evidence branch.

## Subsequent gates

- Stage 1 short default paired product capture/FGS/consent/permissions: BLOCKED by Stage 0, targeted R3 review and approved signer provisioning; no production APK replacement. S7 signer environment was absent for both roles in preflight (no secrets read).
- Stage 2 live vision/voice, approval, AUH4 transfer, recovery and relay bursts: NOT_TESTED, approved gateway/model/account and spending cap not established.
- Stage 3 5-min A/V and 30-min combined: NOT_TESTED.
- Stage 4 wearer UX, gestures, sleep/recovery, natural trial: NOT_TESTED.
- Diagnostic package and synthetic file deliberately retained for failure investigation. No uninstall or deletion performed. Removal of only this diagnostic package requires operator authorization. No new capture until safe ownership/approval gates established. Historical M3/N evidence does not close any new-device gate.

Decision: return R3-03 to RP3/RM with exact evidence. Do not advance to production S7 until corrected reviewed diagnostic passes and paired signer and other preflight gates pass. No main merge or release authorization.

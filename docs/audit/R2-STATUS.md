# R2 status and remaining acceptance gates

Cutoff: 2026-12-05 KST. Evidence is scoped to the exact source/APK, profile and device scenario in each report. A successful host test or source merge is not device acceptance.

| Area | Strongest observed result | Remaining gate |
|---|---|---|
| Review snapshot | N10 and Product UI merged without Git conflicts; M3 ancestry included | Combined Android CI and semantic review remain separate; host replay 8/8 and native policy PASS on R2 checkout; not installed on device |
| M3 | e1040ea: 249/249 tests, native and Gateway tests, both APKs and natural-trial build; push 47488345900 and PR 47488399714 SUCCESS | Real ownership, permissions, composition and final-build regressions |
| N9 | b3b9ea9: push 47515376310 and PR 47515379578 SUCCESS; exact installed APKs documented in S7 | N9 automatic replacement failed to reconnect unattended in physical group restart |
| N10 | 47a2c1e: PR 47518047078 SUCCESS; push 47518042721 FAIL due to Maven HTTP 429 resolving okhttp 4.12.0 | Fresh exact-AP gating implemented; automatic recovery on actual hardware not yet verified |
| Product UI | b46ac0a: push 47504710777 and PR 47506366511 SUCCESS; based on N4; local build success | Final combined UX; semantic conflicts, physical readability and navigation |
| XR/HUD | S5.2 transparent head-following HUD wearer verified; S6 pinch/menu/head-up partly works. M3 actual FOCUSED, 1024x512 swapchain, 300/300 layer submissions in three windows | Final default and opt-in natural build optical view, expanded UI, gesture precision and false positives. Predicted 72Hz is not measured displayed FPS |
| Recording | M3 e1040ea camera-only real 1920x1080 H.264, 311 decoded frames, 10.365189s, nominal 30fps, normal stop/release. Stored file rehashed and decoded with N9 installed | Final candidate new capture, actual FOV/crop, audio and A/V drift, 5/30min, hide HUD continuity, thermal/drop/storage/battery |
| Abnormal stop | M3 force-stop left private .partial; later count zero, cause unknown. Touch stop not proven delivered; keyboard stop succeeded | Orphan policy, storage bound, recovery and reachable stop. Do not export unfinished media |
| AI | N9 host synthetic Gateway 8/8 including JPEG/PCM roundtrip, cancel/truncate, synthetic tool result, media validation/limits, reopen/replay, 429; native host PASS | Actual provider/model/TLS/session, Korean voice, visual understanding, audible response, latency, usage, real utility tool calls; approved live gateway config not established at last S7 preflight |
| Audio | Stock 16kHz PCM capture evidence; playback API smoke only; P/I shared paths integrated | A/V recording, actual mic/speaker path, speech/Gemini contention, echo/NS/AEC. Half-duplex until acoustic performance measured |
| Shared capture | Shared producers and grants implemented/tested | Actual recording + AI image/PCM, ending AI while local recording continues, permission/FGS/focus/network loss and rapid replacement |
| N transport | N8 real Bluetooth/P2P/authenticated saved reconnect; cellular/current uplinks ordinary app UID DNS and HTTPS/IP, cellular repeated 3 times, no manual proxy | N10 group-loss recovery, sustained networking and other applicable routes; no universal Internet/QUIC/IPv6 claim |
| Companion payload | E3 source and tests; N authenticated link evidence | Actual synthetic notification lifecycle and revoke, memo/script, completed MP4 transfer and destination hash, approved AI relay |
| Utilities | Integrated ownership and unit tests | Actual memo/script/translation/recognition, tool confirmation/stale owner rejection, Gemini coexistence |
| System control | V2 ordinary Android volume index 15->14->15 stock evidence; integrated API path | Audible volume, brightness read/write restore, approved app launch; E4 not connected, dimming/panel/recenter not active |
| Privacy | S6 permission revoke; M3 combined camera/notification permission gate and canceled consent; separate local/external grant | Active capture permission/channel revoke, cleanup and true status, external transfer and approval boundary |
| Screen input | Explicitly gated | Approved MediaProjection/digital screen not accepted; no protected content bypass |

## Decisions to scrutinize

- M3 capture ownership is process-scoped and main-confined, separate from HUD visibility. Trace async teardown and replacement, not only ledger tests.
- AI approval/session limit 120s; bounded image/audio/response budgets, manual interrupt, no automatic provider reconnect. Credentials are entered in local controls, not saved. Real provider availability/cost remains unverified.
- A/V AI-ready recording first, then separate external AI approval. Video-only cannot silently add mic; AI-only cannot retrofit recording. This is a current constraint, not a user-mandated final UX.
- Native default vs opt-in natural gesture trial. Verify actual UX routing, status, supported joints, and ownership; do not claim eye gaze or whole-arm tracking.
- N10 is a hypothesis-driven exact SSID availability fix; N9 failure reproduced, Android root cause unproven. Do not bypass user approval or TLS identity.
- Product UI separates controls/diagnostics and compacts status. Git conflict-free does not imply functional compatibility.
- M2 used recovered B2/E2 sources and a substitute D1 path; historical provenance and limitations are in M2-FINAL. M3 is the later review target, not a reason to resurrect old branches.

## Subsequent work (separate from independent audit)

G: deploy/verify operator-approved HTTPS/WSS Gateway using server-side restricted key and synthetic PC client. Test actual image/voice/tool/latency/cost after explicit approval, not ChatGPT subscription credential reuse.

N: finish exact AP recovery and preserve selected uplink/VPN policy. The frozen R2 branch is not N's development branch.

S7: after audit fixes and N acceptance, build one final pinned candidate, coordinate per-scenario device ownership separately from queued ADB commands. Short individual tests, then 5min A/V, then 30min concurrent recording/AI/companion, then wearer/UX and controlled recovery. Classify DEVICE_VERIFIED / PARTIAL / NOT_TESTED / BLOCKED / FAIL with exact source/APK/hash and sanitized evidence. Stop on unsafe thermal state, candidate/owner mismatch or invalid consent. No main merge until blockers and acceptance gates resolved.

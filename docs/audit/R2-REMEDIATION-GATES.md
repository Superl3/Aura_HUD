# R2 implementation handoff and acceptance gates

## RM — Composition and release gate

Start at AUDIT.md and original R2-001/005/018/020/031/032. RM owns the actual startup/approval/lifecycle boundary; implement tests that invoke production logic and Android service lifecycle, not a disconnected state-machine alone.

- R2-001: distinguish preflight rejection (never call startForegroundService) from a service already started with a platform promotion obligation. Handle cancellation before dispatch, expiry/token mismatch, runtime permission race, channel disabled, duplicate starts, stop during teardown, and foreground promotion exception. Do not merely move startForeground before permission checks, use an unauthorized camera/microphone type, or assume stopSelf alone clears a pending promotion deadline. Verify API34+ semantics and use a lawful start/bind/promotion handshake where necessary. Maintain visible notifications and no capture before grant + promotion. Exact device trigger remains S7 validation.
- R2-005: arming delay alone is not consent. Explicitly separate interruption from approval; do not reinterpret the same Enter/SELECT in an ambiguous state. Bind approval to prompt identity, current owner, generation, call/turn, preview content and fresh deliberate input; fail closed on timeouts/replacement. Coordinate RI on stopping playback before prompt and handling cancelled calls.
- R2-013 call-site with RP: before new reservation or on safe process startup when no active owner, run recovery with bounded scope. Never blindly delete all .partial files; distinguish orphaned invalid vs salvageable completed data. Record cause and result without private content.
- R2-014 UI: distinguish local A/V only vs explicit AI-ready mode. R2-018 report file result only from exact recording completion. R2-020 choose honest activity status policy; keep existing hidden semantics unless a deliberate opt-in/approved indicator policy replaces them. Preserve local capture independent of HUD.
- R2-031: wrapper with distribution integrity, review reproducible dependency locks/verification metadata, fail build if exact HEV ABI/provenance missing or stale, verify native licenses, document clean Linux build. Do not store signing secrets or private keystore. Stable compatible test signer requires user/operator provisioning and proof; do not uninstall/clear data or change package identity without approval. Natural trial must be identified independently by profile/version/build manifest and exact hash. Maven 429 remains an external availability failure; don't suppress errors or loosen dependency trust.

## RP — Media

Own hardware media engine and tests. R2-004/006/013/014/028/029 + R2-003 producer and R2-011. Preserve single mic and camera gates and no external data from local-only mode. Separate capture read from encoder drain, bounded queues with observed drops/overruns, timestamp domains and monotonic PTS. Prove real finalize/rename failure paths preserve valid recording, not merely a mocked happy path. Preserve valid-but-not-finalizable artifact in private recovery state if needed; never offer unverified partial for export. Provide explicit size/duration policy rather than claiming >4GB support. Coordinate interface changes with RM/RI; P does not edit their app adapters.

## RI — Realtime & gateway

Own Realtime controller/transport/provider and PuckRealtimePorts/M3RealtimeSession adapters. R2-002/003 consumer/007/012/015/016/021/022/023/024/032. Use session byte budgets and bounded event counts, not fixed 8-packet queue. Queue at least the allowed ordinary response burst with exact PCM bytes; keep interrupt/cancel responsive even under load. Measure actual AudioTrack presented duration at interruption (no estimated or invented playback), retain owner until cleanup. Preserve consent/epoch checks at actual send boundary. Handle drops explicitly; do not create silent audio, send stale samples or weaken privacy. Separate recoverable turn errors from fatal auth/consent/protocol failures.

Extend synthetic replay/controller tests for realistic fast 20s audio, a slow fake output sink, multiple function calls, concurrent control events, cancellation, errors, late frames, burst 300 events and stale approval/revocation. Assert bytes, order, bounded memory and cancellation. Existing 8/8 tests are insufficient. G deployment/model compatibility can proceed independently on PC only with authorized operator credentials; do not read actual stored keys or make live paid calls without approval. Current model IDs must be checked, not assumed invalid or valid from auditor knowledge.

## RX — OpenXR and natural UX

R2-008/009/019/020 renderer/030/032. Retain single native XR session and explicit Managed fallback. Differentiate optional tracking errors from session/instance loss. Reject old-generation samples after reentry; test STOPPING->IDLE->READY and real loss; maintain wait/begin/end pairing and no runaway restart. Fix visible revision race without keeping hidden content displayed. Remove assert side effects and test with release flags; avoid rearchitecting HUD design. Report actual device acceptance pending for tracking capabilities/optics/color.

## N — Existing connectivity session

Re-evaluate R2-010/017/025/026/027 and R2-032 on current N, not N10. Do not repeat N11/N12 work without checking actual code. Add Linux repeated SOCKS test before attributing flakiness solely to Windows; no disabling failures. Respect authenticated identity, saved profile, explicit relay and VPN approvals, no silent fallback. Keep real connectivity work separate from other lanes until N acceptance; send exact final SHA and N10->final delta evidence for targeted audit. No broad merge of M3 or other repairs into N until RM coordinates.

## Mandatory integration gates

1. Source fixes and regression evidence for R2-001,002,003,004,005,006 (simulation/diagnostics before device),007,013,031,032. Also assess R2-008 and 010 before real sustained use; require disposition for every other ID. No arbitrary relaxation of budgets/consent to make tests pass.
2. RM integrates accepted lane changes once and accepted N once, resolves common contract/manifest/build/profile differences and runs exact full clean Linux CI. Include realistic replay, C++ tests and repeated Linux bridge regressions; retain failures and explain them. No final APK certification on a local test count or old CI.
3. Targeted independent re-review of fixes and N10->accepted N delta. Auditor uses one new fixed snapshot and issue ledger; no broad new branches. Fix confirmed remaining P0 before S7.
4. S7 uses exact source/profile/signer/APK hashes and shared-device scenario lease (not just per-command ADB queue). First short capture/consent/revoke/failure recovery and AI setup, then 5min A/V, then long combined workload. Test disabled notification channel and early stop on actual API34, fast real response >10s and interruption, capture error salvage, PCM drift, XR restore, network recovery, actual gestures and optical/audio output. Device and provider tests only after appropriate explicit approvals. No E4 or screen capture claimed active.
5. Release decision only after evidence, not after code merge; preserve main and audit branch. No additional broad feature development during blocker remediation.

# X — OpenXR expansion handoff and capability matrix

Status: implementation candidate; device and integration gates HOLD until new evidence.
Base: 4b8019419dc2c947ae84d814ec0f2ed063aea270. Target: integration/m3-ai-media. Owned changes only under hud-renderer/.
Shared tracking contract request: [#17](https://github.com/Superl3/Aura_HUD/issues/17).
No production manifest, shared contracts, U-owned presentation/raster, or main changes.

## Evidence and status

| Capability | Existing stock evidence | X implementation / outstanding gate |
|---|---|---|
| Native Android XR loader, runtime 1.0.0 | S5.2 verified | Retain pinned loader 1.1.65, API 1.0 request |
| VIEW-relative additive quad | S5.2 visual verification; ~72 submissions/s, not display FPS | Keep existing geometry, transparent blend priority and single session |
| LOCAL head / both hands, thumb/index | S6 live ingress and gesture evidence | Preserve flags, time, permission, epoch and callback ABI |
| Palm, wrist and all 26 joints per hand | NOT_TESTED on device | Opt-in same-locate sidecar, test decode and loss; device validity counts pending |
| Reference space inventory | VIEW and LOCAL verified historically | Enumerate and log actual runtime list; stage etc. not assumed |
| View configs, swapchain formats, limits | Previously selected stereo RGBA and additive supported | XR_CAP logs actual lists/limits; new values pending |
| Additional composition layers, cylinder, spatial layout | NOT_TESTED | Inventory only; no new layer or geometry changes |
| Action System and hand interaction profiles | NOT_TESTED | Resolve core symbols, enumerate extensions; no binding, no attach, no input support claim |
| Eye gaze, anchor, depth, passthrough API | NOT_TESTED | Do not infer capability from headers or optical transparency; no enable or permission request |
| Focus, hidden/no layer, lifecycle | S5.2/S6 partial device evidence | Require VISIBLE or FOCUSED plus shouldRender and current content; keep empty frame submission and single-owner teardown |
| CPU/GPU, thermal and media/AI coexistence | NOT_TESTED | Measure elapsed phase durations and uploads; GPU/thermal and P/I integrated tests remain open |

References: [S4](../evidence/stock-device/xr-s4/S4_SESSION_EVIDENCE.md),
[S5.2](../evidence/stock-device/xr-view/S52_VISUAL_EVIDENCE.md),
[S6](../evidence/stock-device/s6/S6-INPUT-AND-GESTURE.md),
[XR matrix](../evidence/stock-device/XR_RUNTIME_MATRIX.md),
[M0](../docs/integration/M0-HANDOFF.md), [M2](../docs/integration/M2-FINAL.md).
Pinned local AAR SHA256 a298c326085b09181c85235fb04d37510939bd30938ed4322c093c09780e8643
matched S5.2; actual header XR_CURRENT_API_VERSION=1.1.65, XR_HAND_JOINT_COUNT_EXT=26.
Runtime advertisement is not equivalent to enabling, function resolution, permission or successful use.

## M3 / U handoff

Current shared NativeTrackingSink is unchanged. Renderer-local FullHandTrackingSink is opt-in
and accepts onTrackingFrameWithJoints(frame, left, right) INSTEAD of a second legacy callback.
Head/tips keep existing five-pose ABI and flags. Sidecar has exactly 52 flags and 364 floats,
left then right, 26 joint poses in pinned XR_HAND_JOINT_SET_DEFAULT_EXT order.
Inactive or absent hand is null; flags distinguish validity and tracking; no previous sample
or capture timestamp substitution. Same generation, predicted time, receipt time and LOCAL as
legacy frame. No extra xrLocateHandJointsEXT calls. Existing sink gets no extra JNI transfer
or DTO allocation. M3 must move/approve the additive shared contract and wire B/U without a
feature-to-renderer dependency; consumer stale rejection remains required. U controls HUD UX
and gesture interpretation. No local test/s6-palm-ux code promoted as baseline.

## Performance and ownership

Two reusable native CPU pixel buffers; each is 2 MiB. A snapshot retains shared ownership
during upload; a busy buffer is not overwritten, fallback transient allocation if both held.
Pool drops on final owner teardown. No raster API or content changes, no new GPU layer.
XR_PERF every 300 frames and on normal end: period (runtime predicted period, not measured
display FPS), wait/begin/track/upload/end wall-clock durations on worker, layer and upload
counts. skipped means not eligible for a layer (visibility/shouldRender/exit), not missed
display frames. Upload mean only over uploads; tracking mean includes no-op paths.
These do not measure actual CPU cycles/GPU timing or establish a performance improvement.
VISIBLE without focus remains eligible for rendering, but tracking requires focus.
Existing cancellation, XR teardown quarantine, native/managed exclusivity preserved.

## Local evidence and reproducibility caveat

Previous isolated Windows X worktree (same baseline) built with pinned Gradle 9.6.0,
SDK 36, NDK 27.0.12077973, Java 17. Full offline Gradle suite: 165 tests / 0 failure /
0 error / 0 skipped; both APKs built. WSL g++ C++17 host test passed. Initial test worker
failed due to PATH parsing (Sunshine entry); sanitized process-local PATH fixed it.
Standalone probe build passed after correcting AGP SourceSet provider usage.
Local APK SHA256:
- Puck 54177dfe31d5b291dc0e6b793fed4b1a98db45f41f446ed40408ba09aa2ee9d5
- Phone 2bb71b8d9b82f91e13bbd1b2fa54d7957664cc222202dca836336c91d155d41a
- Probe 98151817a17aac8a42b1efd147a3f9d4175c69649cbead5cfa63edd1035e043a

Exact native renderer and loader bytes matched between local Puck and probe APK:
54f419ab417bc9341d7386a3597c7bad72acc383fee70ba152d67a9418f0c3f6 and
49a3cb45735a23e596711ba3127e407cd34a0ce2ed09dbd4f1d1839006b96d0f respectively.
Installed separate com.aurahud.stockx successfully and launch returned Status ok.
Previous AuraHUD native session END frames=17973 layers=6016 uploads=29 was observed
before probe launch; this was prior build evidence, NOT X metrics. Puck Asleep, system
visibility barrier resumed; no X logs obtained. No forced wake, permission grant or
replacement of existing AuraHUD. New extension inventory, joint samples and timing
still NOT_TESTED.

Local MCP disconnected (session terminated / HTTP 429) before commit/push. This remote
candidate was reconstructed from the exact recorded edit scripts and baseline via GitHub
Git objects; local byte-for-byte equivalence could not be rechecked. The above test and APK
results apply to the local implementation only, not proof of this remote commit's CI.
Check current push and PR CI, source hashes and probe rebuild separately.

## Device acceptance

Use [probe instructions](probe/README.md) on reserved awake Puck, stationary wearer.
Record precise build hash, XR_CAP inventory, session transition, visible synthetic
quad and hide, TRACK_END per-hand validity and XR_PERF; no raw pose recording.
Compare baseline and X on identical lighting/visibility/gesture workload; record CPU
process load, memory, GPU counters only if accessible, temperature, frame period,
wait/end/max durations and layer count. Separate test for HIDDEN, VISIBLE, FOCUSED,
focus loss/recovery and 20 relaunches; no second XR session. Test P/I co-load only on
M3's integrated APK after independent capture/consent/provider checks, with actual
recording and AI streaming active and opt-in. Keep optional extensions disabled
until enumerated, appropriate properties/permissions verified and feature-specific test.

# RX3 R3 focused correction handoff

Base: `0678cd3451cc640baf9a85e35a89f8745c8b534c` (integration/r3-remediation).
Branch: `fix/r3-xr`. PR target: `integration/r3-remediation`.
Frozen report: 79,386 bytes, SHA256
`a747c472fd430ae2f5dbd70712a9b2d9651be673bb290d4350093478b8a18aa9`.
Only hud-renderer files changed; no app, shared lock/CI, audit snapshot, main,
device, credentials, provider or other lane's checkout touched. Exact commit
SHA and remote workflow outcomes are recorded on the PR for this report.

| R3 ID | Disposition | Production changes and evidence | Remaining gate |
|---|---|---|---|
| R3-13a | FIXED_CODE / DEVICE_PENDING | OptionalHands + TrackingSampler: transient create/locate failures may re-arm only on a successful new xrBeginSession (max two rearms per capability per worker). Permanent unsupported errors and unconfirmed destruction never re-arm. Head capability has independent cap. True XR loss remains fatal. Actual TrackingSampler host fault injection covers failed create/locate, head TIME_INVALID, permanent unsupported, quarantine, same-cycle no retry, fresh-cycle recovery and exhaustion. | Actual focus/STOPPING→IDLE→READY, head/hand recovery, gesture generation and thermal/stability observations. |
| R3-13b | FIXED_CODE / DEVICE_PENDING | LatestRaster publishes a completed request in the same visibility epoch, retaining one newest pending request; continuous updates no longer prevent all visible progress. Native owner, hide, pause and exact approval preview replacement remain barriers. Visible intermediate revisions within one epoch may coalesce; do not treat ordinary page publication as approval evidence. | Streaming captions and teleprompter at 250 ms cadence; measure update latency and observe hide/reveal, no old approval prompt. |
| R3-15 | FIXED_CODE (renderer contract) / RM_INTEGRATION_REQUIRED / DEVICE_PENDING | HudApprovalPreview, HudApprovalReceipt, NativeHudHost.render(..., approvalPreview), approvalReceipt(...). Exact DEVICE Message and fully fitting body required. Marker reaches mailbox, upload and actual xrEndFrame boundary. Synchronous receipt query; no receipt from publish/READY/upload alone. Receipt continuity changes on loss, stale frame gap, hidden/replacement, failed/zero layer, owner change. | RM must wire before any sensitive approval; actual optical perception cannot be proven by xrEndFrame. Test on S7 with exact prompt, blocked/idle/unfocused/stalled renderer, hide/reveal, cancellation, fresh F2 and dispatch. |
| R3-14 (module portion) | FIXED_CODE | RM intake already invokes Gradle nativeHostTest in shared workflow. Module requires pinned headers; bare script explicitly prints SKIP, required mode without headers fails. No shared workflow changes. | Verify exact Linux push/PR CI and integrated run. |

## RM approval contract (mandatory integration before sensitive tools)

Public API in package `io.github.superl3.aurahud.renderer`:

```kotlin
val preview = HudApprovalPreview(previewText) // NEW instance per ticket
host.render(state, feedback, approvalPreview = preview)
val receipt: HudApprovalReceipt? = host.approvalReceipt(preview)
```

- Main thread only. `NativeRenderBinding.render` must forward the third argument;
  `MainActivity.drawBackend` must supply the same ticket instance for the exact
  `HudContent.Message(preview.text, DataOrigin.DEVICE)` on every redraw.
  All other content uses null; any mismatch fails closed. Managed and Mock
  return no approval receipt; never use a visibility estimate as fallback.
- Prompt identity is per ticket, not string equality. Receipt equality binds
  exact preview ID, native owner token and continuous submission serial.
  Receipt is null until a focused, renderable, nonzero XR layer containing the
  exact fully laid-out prompt successfully completes xrEndFrame. Ordinary
  publish, upload and session READY are insufficient. StaticLayout body
  length, line ends, line widths, height and ellipsis are checked. A partial
  prompt is not published as eligible.
- Native synchronously revokes on hide/replacement/cancel, focus loss,
  STOPPING/IDLE, events lost, failed/non-renderable/zero-layer submission,
  terminal run and >250 ms without fresh submission; CLOCK_BOOTTIME on
  Android includes suspend. A later successful frame has a new receipt.
  A runtime event not yet observed, or physical obscuration, cannot be
  detected by this contract. It proves a recent accepted XR submission,
  not user gaze, comprehension or optical perception.
- Poll receipt within the existing approval timeout; arm only after nonnull
  receipt, preserve it, and start existing fresh deliberate input delay then.
  At F2 and immediately before accepting/dispatching the protected operation,
  require current receipt == armed receipt and all existing owner, lease,
  session, grant, data, tool-call, audio-quiet, time and input gates. If the
  receipt becomes null or changes while armed, cancel ticket rather than
  silently re-arm; user must see and approve a fresh ticket. No blind F2.
- Existing confirmRealtimeTool clears its preview in finally; RM must retain
  ticket/preview through the final protected-operation authorization check
  (or perform that check and authorize the specific operation inside the
  ticket scope) before cleanup/redraw. Never relax a gate to make a receipt
  pass, and revalidate mutable data and grant at their existing boundaries.
  Renderer never authorizes tools, changes HUD ownership, or initiates
  network calls. Existing app code compiled unmodified; RM integration is
  explicitly outstanding.

## Exact local verification

Host: isolated Windows checkout; JDK17, SDK36, NDK27, Gradle 9.6.0, strict
existing dependency verification/locks; WSL Ubuntu 24.04 g++ host tests.
No ADB, optical tests or real provider calls.

- BASE real TrackingSampler fault harness: injected second create
  XR_ERROR_LIMIT_REACHED then STOPPING/READY; output
  `BASE after STOPPING/READY: hand=0 creates=2`, assertion failed. New test
  drives `sessionBegan()` at the same successful begin boundary and proves
  retry cap and actual degradation/recovery of tracking callbacks.
- BASE LatestRaster restored temporarily in RX3-only checkout, targeted
  regression `LatestRasterTest.neverEndingUpdatesMakeProgressAtEveryWorkerCompletion`
  failed (AssertionError line 24, 1/1 failed, Gradle exit 1). Restored fixed
  source; full final suite PASS.
- Final command:
  `gradle --offline --no-daemon --max-workers=2 --console=plain :hud-renderer:extractNativeHostHeaders :hud-renderer:testDebugUnitTest :hud-renderer:assembleDebug :hardware:testDebugUnitTest :app:testDebugUnitTest`
  BUILD SUCCESSFUL in 41s (190 tasks, 16 executed, 174 up-to-date);
  ARM64 CMake native rebuild executed, renderer 43/43, hardware 78/78,
  app 48/48; zero failures/errors/skips. App tests are compatibility evidence
  only, not proof of RM's new approval wiring.
- WSL from repository root, pinned extracted headers:
  `RX_NATIVE_HEADERS=$PWD/hud-renderer/build/native-host-headers RX_REQUIRE_NATIVE_HEADERS=1 bash hud-renderer/src/test/cpp/run-host-tests.sh`.
  Native mailbox/frame/lifecycle/optional tracking/color/approval and actual
  TrackingSampler fault injection PASS, both debug and -O2 -DNDEBUG (4/4).
  Boundary harness invokes production finishPresentedFrame with injected
  xrEndFrame results and hide-during-submit; tests wrong identity, zero/failure,
  stale frame, focus/visibility invalidation, same preview redraw continuity,
  owner replacement and cancellation. This is actual production logic with
  injected runtime endpoints, not real optical output.
- `python tools/ci/check_kotlin_text.py`: PASS.
- No full APK/HEV build locally; remote Linux workflow exercises existing
  complete pipeline. Local StaticLayout completeness predicate tests use
  injected layout metrics, and Android renderer compiles; actual device font
  layout/legibility and compositor behavior still need S7.

## S7/RM acceptance (no device operation here)

1. Integrate this exact lane head once; do not remerge historical R2 branches.
2. Verify real RM flow: before any render receipt, on wrong/new prompt,
   IDLE, focus loss, hidden, clipped text, stale frame, old receipt after
   recovery, stale/repeated F2, or revoked grant: no tool dispatch. One
   fresh explicit input after actual accepted exact prompt may authorize
   only the matching operation under original policy.
3. Check stable tracking after optional transient error and actual new READY,
   no unbounded retry or failed-destroy resurrection, no second XR owner.
4. Verify caption progress, hidden zero-layer and optical status; measure
   real submission cadence. 250 ms freshness and two re-arms are conservative
   implementation policy choices, not empirically tuned device parameters.
5. S7 remains HOLD until RN/RP3 and RM integration, full exact CI,
   targeted review and separately approved device/provider gates.

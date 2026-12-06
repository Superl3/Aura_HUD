# A2 — Renderer and native tracking handoff

Base 59a75ce4bd4925a5bec75332994e78a925be0a3f (merged PR #8); target integration/m-review-20261205. Target at start 4a9100a28012919b48fb5d3bf92a41977d2130d0 differs only in M0 handoff docs. F2 page-index fix preserved. Main untouched. A2 owns hud-renderer/ only. See verified build and PR record below. No new Aura test yet.

## M1 public API (Main thread)

```kotlin
val host = NativeHudHost(activity, trackingSink = hardwareSink,
    onInterruption = { reason ->
        // Main, possibly during already-resumed constructor.
        // M revokes HUD ownership and cancels/resets features; do not route input to A.
        coordinator.hideAndStop(reason)
    })
host.render(coordinatorState) // fresh HudState after each M/C publication
host.setPlacement(HudPlacement(HudPosition.TOP, 1f))
// Activity lifecycle observed automatically; close is idempotent and nonblocking.
host.close()
```

NativeHudHost never accepts HudAction or InputEvent, rotates Menu.items, selects features, or owns idle timers. First item emphasized; list order unchanged. HIDDEN projects null, no layer; current visual equality skips raster/upload. Teleprompter.position is page index; page text including footer preserved in projection. Android raster limits pathological text to 4096 UTF-16 units without splitting a surrogate; display uses StaticLayout ellipsizing. Mock-only HudHost(activity,onAction) retains bootstrap toggle and no XR. M1 must instantiate NativeHudHost, not legacy HudHost.Backend.NATIVE/onInput. Those old live APIs are intentionally removed. No app or manifest changes.

For Managed, M acquires XrSessionOwnership.acquire(XrBackend.MANAGED) **before** Session.create, retains until managed session teardown, then uses ManagedHudRenderer(activity,session,lease,onInterruption). Render(state), updatePlacement(placement), updateHeadPose(trackedPerceptionPose: Pose?) on Main. Null on tracking/permission loss, no stale pose replay. Renderer explicitly attaches panel to activitySpace, hides on pause/loss and disposes on close/error; M owns session, mainPanel visibility, lifecycle/transition and permissions. M catches constructor failure and hides. Never instantiate another managed session to supply native tracking. No automatic fallback. M1 explicitly switches only after native lease free.

Callbacks HudRendererInterruption: LIFECYCLE_PAUSED/CLOSED (once per active lifecycle interruption), SESSION_ENDED (unexpected normal foreground exit), OWNER_BUSY_TIMEOUT, MANIFEST_MISMATCH, RUNTIME_FAILURE, TEARDOWN_UNCONFIRMED. Failure latches terminal; M may create a fresh host after explicit recovery, not retry indefinitely. Pause hides and suppresses tracking; tolerate transient S5.2 startup pause without forcing exit. Stop/destroy request native exit. Foreground replacement waits for owner release using 100 ms retry, maximum 5 seconds per uninterrupted foreground wait, never on paused/destroyed host. Native worker releases lease only after actual native teardown and tracking generation end. If vendor xrWaitFrame or teardown blocks, lease remains held, no forced release. Destruction results are checked: if xrDestroyInstance is not confirmed successful, both native reservation and process lease are quarantined until process exit (TEARDOWN_UNCONFIRMED). A successful parent destruction releases children per OpenXR handle lifetime; child cleanup errors still report runtime failure. If session and instance destruction both fail, EGL is retained to avoid invalidating live runtime binding. Normal stale publish/place after worker teardown is not misclassified as a new runtime failure. Cancelled worker identity is permanently invalid even if Activity foreground epoch changes. Normal stop across lifecycle resume may restart; runtime failure terminal.

## B2 same-session tracking bridge (M2)

Public integration boundary frozen core-contract NativeTrackingSink; M supplies B2 sink when creating NativeHudHost. Null sink disables sampling. No raw XrSession/XrSpace handles escape. OpenXR loader 1.1.65, runtime requested API 1.0, existing NDK 27.0.12077973/CMake 3.22.1, GLES3 arm64 only. Uses OpenXR core xrEnumerateReferenceSpaces, xrCreateReferenceSpace(LOCAL), xrLocateSpace(VIEW,LOCAL,predictedDisplayTime). Hand support only if instance extension XR_EXT_hand_tracking is enumerated/enabled, XrSystemHandTrackingPropertiesEXT.supportsHandTracking true, LOCAL exists and all three extension entry points resolve. Creates two XR_HAND_JOINT_SET_DEFAULT_EXT trackers only with HAND_TRACKING permission and focused foreground. Unsupported local/hand extension/system/function reports headSupported/handSupported=false independently of permissions; unexpected XR errors fail renderer closed and notify M (not fabricated unavailable data). Explicit unsupported tracker creation/locate downgrades negotiated support.

Native worker checks HEAD_TRACKING/HAND_TRACKING before sampling and at JNI ingress (Activity.checkSelfPermission; no permission request by renderer). M owns permission/consent. Only focused, foreground and active worker samples, including HIDDEN HUD. Calls onTrackingStarted with a new TrackingGeneration, onTrackingFrame with current generation, onTrackingEnded before ownership release. On permission change, focus loss, pause, lifecycle epoch change even between frames, LOCAL reset or end, invalidate generation; no previous pose substituted. LOCAL reference-change event ends old generation at notification and suppresses samples until predictedDisplayTime reaches latest pending changeTime. Event loss invalidates generation. Permission revoke mid-sample discards receipt and ends generation. Trackers destroyed on revoke/focus loss/teardown. A runtime-blocked frame may defer worker end; M lifecycle callback immediate and B must expire 300 ms gaps and invalidate its queued gesture events.

NativeTrackingFrame.receivedElapsedRealtimeNanos sampled from Android SystemClock.elapsedRealtimeNanos at JNI frame ingress, before permission recheck/DTO decode. predictedDisplayTimeXr opaque, never mixed with receipt time. Position/orientation valid and tracked flags independent (raw XR bit mapping). Invalid components NaN; active hands carry thumb/index joint flags and pose, inactive -> false/null tips, missing/ungranted -> null. All locations same LOCAL and predicted time. Quaternion raw x/y/z/w; B normalizes only finite nonzero and validates usableOrientation/usablePosition per M0. B tags queued work with original generation, rejects stale/nonmonotonic/expired samples. No private data logging. JNI uses reusable arrays on owner worker; decoder produces immutable DTOs. Direct ordered calls to B sink per M0 nonblocking contract: B must not perform blocking work or Main-thread rendezvous; thrown callback fails renderer closed. Per-frame permission query cost and actual callback timing require device measurement.

Official API references reviewed: Android XR extension support https://developer.android.com/develop/xr/openxr/extensions (XR_EXT_hand_tracking/HAND_TRACKING); Khronos 1.1.65 specification https://registry.khronos.org/OpenXR/specs/1.1/html/xrspec.html ; https://registry.khronos.org/OpenXR/specs/1.1/man/html/xrLocateHandJointsEXT.html ; https://registry.khronos.org/OpenXR/specs/1.1/man/html/XrEventDataReferenceSpaceChangePending.html . Documentation, not proof of Aura native support. S4 verified managed tracking only; S5.2 verified native VIEW-relative quad only.

## Review and verification
- F6: live presentation-only; no A idle/input handling. C/M cross-module serialized dispatch still M1 gate.
- F7: bounded transient owner retry, cancellation, exclusive gate preserved; actual Puck rapid replacement/managed transition not tested.
- M2: same-session tracking JNI bridge implemented; fake sink and host policy tests, actual native extension/joints/head/permission delivery not tested. B2 consumption and M1 composition remaining.
- F2 preserved: late short page 42, emoji, footer regression retained.
- Native path retains additive priority, transparent alpha fallback only if enumerated, no opaque fallback, same 1024x512 GLES texture and VIEW quad. Geometry/scale do not cause upload. Raster quality, actual FOV/optical transparency, Korean/English readability, dark jitter and frame timing unmeasured. HIDDEN zero submitted layer when observed by native frame; one in-flight compositor frame may still be visible at transition.
- Regression: HudPresentationTest (ordered first item, hidden, cache, F2, no live timer/state replay, bounded text, placement/exclusivity); NativeOwnerRetryTest (process lease under old owner, retry pause/timeout/terminal failure, native-managed exclusion); NativeTrackingIngressTest (flags, time, inactive/unsupported, generation end/restart, callback exception); mailbox_test.cpp (hidden/upload/ownership/LOCAL reset/support/epoch policy). Host tests do not execute vendor OpenXR or JNI.
- Device-only: exact M1 APK, permission and real native LOCAL/hand negotiation, both hands/tip validity and loss/revoke/regrant, LOCAL recenter, focus, time monotonicity/B2 gesture latency, unmanaged input attribution, hide/show 100x and rapid 20x lifecycle cycles, explicit managed transition, optical FOV/darkness and 30–60 minute stability, GPU/CPU thermal and resource cleanup. No background tracking permission. No test installation or firmware changes.

Additional regression: NativeRunControlTest verifies cancelled worker identity cannot be reused or invalidate newer run; host mailbox tests verify cancel retains ownership and teardown confirmation/quarantine policy. Actual vendor teardown error remains device-only/unreproduced.

## Verified build and PR record

- PR: [#10](https://github.com/Superl3/Aura_HUD/pull/10), feature/a2-renderer → integration/m-review-20261205. No direct merge.
- HEAD_SHA of verified implementation (before this evidence-only documentation commit): `c8524a5b819b6dae27c8d505055c43415ff3fcd9`. This final document-only follow-up does not change any source or tests; the current PR head is authoritative for the complete branch SHA.
- PR synthetic merge SHA tested: `316a199714ec50fb303dd874a1fdd59a45f3e70f`.
- [Push CI 47408038695](https://github.com/Superl3/Aura_HUD/actions/runs/47408038695): SUCCESS. [PR CI 47408048034](https://github.com/Superl3/Aura_HUD/actions/runs/47408048034): SUCCESS, build job 145303953323. Superseded implementation runs 47407682471 and 47407722975 cancelled by newer head, not accepted as build evidence.
- PR CI integration-evidence: **89 tests, 0 failures, 0 errors, 0 skipped**, up from M0 79. Native mailbox/frame policy PASS; configure/build CMake arm64-v8a, Kotlin compilation, testDebugUnitTest, Puck/Phone assembleDebug and artifact upload successful. Artifact IDs: integration-evidence 15880371861, unit tests 15880845923, Puck 15880237708, Phone 15881120370. These APKs are compile evidence, not Aura installation or M1 production composition evidence.
- Independent host check: exact four source/script Git blob hashes verified against the implementation commit; repository run-host-tests.sh with g++ 14.2.0 C++17, -Wall -Wextra -Werror -pthread: PASS. Independent stubbed-Android JNI callback ingress smoke using actual Kotlin DTO/ingress/callback/bridge sources, kotlinc 1.9.0 and JRE21: PASS; javap descriptors verified epoch()J, permissionMask()I, started(ZZ)V, ended()V, frame(JJII[I[F)Z and NativeBridge.run(Activity,long,NativeTrackingCallbacks)I. Supplemental check, not pinned Android toolchain or device execution. Local Windows connector unavailable (HTTP 429); sandbox lacks Android SDK/Gradle and remote DNS. Full Android compile and unit tests executed on GitHub CI instead.
- F6/F7/M2: implemented and host/CI verified at A boundary; device behavior and cross-module composition/consumption remain NOT_TESTED. No B2/M1 dependency added. F2 retained. No native XR hand/LOCAL runtime support claimed until tested with actual Aura.

### Changed files (24, all owned by A2)

- `hud-renderer/A2-HANDOFF.md`
- `hud-renderer/README.md`
- `hud-renderer/consumer-rules.pro`
- `hud-renderer/src/main/cpp/HudMailbox.h`
- `hud-renderer/src/main/cpp/NativeTracking.h`
- `hud-renderer/src/main/cpp/TrackingPolicy.h`
- `hud-renderer/src/main/cpp/native_hud.cpp`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/HudHost.kt`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/HudPresentation.kt`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/HudRaster.kt`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/LivePresentation.kt`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/ManagedHudRenderer.kt`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/NativeBridge.kt`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/NativeHudHost.kt`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/NativeHudRenderer.kt`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/NativeOwnerRetry.kt`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/NativeRunControl.kt`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/NativeTrackingCallbacks.kt`
- `hud-renderer/src/main/kotlin/io/github/superl3/aurahud/renderer/NativeTrackingIngress.kt`
- `hud-renderer/src/test/cpp/mailbox_test.cpp`
- `hud-renderer/src/test/kotlin/io/github/superl3/aurahud/renderer/HudPresentationTest.kt`
- `hud-renderer/src/test/kotlin/io/github/superl3/aurahud/renderer/NativeOwnerRetryTest.kt`
- `hud-renderer/src/test/kotlin/io/github/superl3/aurahud/renderer/NativeRunControlTest.kt`
- `hud-renderer/src/test/kotlin/io/github/superl3/aurahud/renderer/NativeTrackingIngressTest.kt`

# V — Aura system control handoff

V2 update: read [V2-HANDOFF.md](V2-HANDOFF.md) for the optional accessibility adapter and explicit test-only modes. This V1 report is historical.

Status: isolated Android library, host tests + stock-device read-only app probe.
Not yet composed into the production app. V does not modify app/, core-contract/,
hardware/, hud-renderer/, companion transport, or shared CI policy.

## Integration contract for M3/M4

- BASE: 4b8019419dc2c947ae84d814ec0f2ed063aea270
- Branch: feature/v-system-control; target integration/m3-ai-media.
- Module: system-control, Kotlin package io.github.superl3.aurahud.systemcontrol.
- The only shared Gradle change is additive `include(":system-control")`.
  M3 owns actual app dependency, merged permissions and policy.
- Construct one `SystemControlController(AndroidSystemControl(context), authorization)`
  at composition scope. Expose only the controller, never the mutable backend or
  the authorization callback, to HUD, remote and AI adapters.
- `ControlAuthorization` is trusted application logic (default deny); keep user
  authorization and companion generation/AI session checks outside model input.
  Check authorization immediately before dispatch; recheck after suspension as
  appropriate. An Android call already issued cannot be atomically revoked.
- `execute(SystemCommand)` is suspend and serialized within the instance.
  Do not re-tag queued old session commands with new consent. Cancel outstanding
  session work at revocation; an OS write already in flight may still apply.
  Read state again before retry or display of a canceled/unconfirmed mutation.
- `ReadState` returns current media stream index/min/max, global brightness
  value/mode/write permission, and Android thermal status (not degrees Celsius).
- `SetMediaVolume(index)` accepts the reported stream index range.
  `SetBrightness(level)` accepts 1..255, requires user-approved WRITE_SETTINGS,
  and refuses automatic brightness. Never change brightness mode implicitly.
- `Launch(ApprovedApp)` permits only YouTube XR and Maps 2D. Composition must
  additionally require deliberate foreground navigation, account for XR/media
  ownership, and surface launch as REQUESTED, not foreground/display proof.
- `SetDimming`, `Recenter`, `ArrangePanels`, `OpenLauncher` are typed
  placeholders that return NOT_VERIFIED; no shell or hidden Binder invocation.
- APPLIED_READBACK means subsequent Android state matched, not measured optical
  or acoustic effect. ALREADY_SET means no write issued. NOT_CONFIRMED is never
  success. No automatic repeated writes, privilege fallback, or permission grants.
- No camera, microphone, recording, screen capture, accessibility, IME, or OpenXR
  session ownership. Keep these with P, D4, E4 and X. No raw shell tool for AI.

## Permissions and test coverage

Library manifest declares normal MODIFY_AUDIO_SETTINGS and WRITE_SETTINGS
(special access, not granted by declaration) and two narrow package visibility
queries. M3 must decide when to include the library and expose the explicit
user-initiated settings flow; never silently grant the special access.

Unit tests cover default deny, authorization revocation before write, bounds,
fixed volume, automatic brightness, permission denial, readback, no mutation
retry, missing state, cancellation, app launch request, XR fail-closed behavior,
and serialization.

Build:
```sh
gradle :system-control:testDebugUnitTest :system-control:assembleDebug :system-control:assembleDebugAndroidTest
```
The optional instrumentation APK is a separate, non-foreground test package.
Run only on an idle approved device:
```sh
adb install system-control/build/outputs/apk/androidTest/debug/system-control-debug-androidTest.apk
adb shell am instrument -w io.github.superl3.aurahud.systemcontrol.test/io.github.superl3.aurahud.systemcontrol.ReadOnlyProbe
adb uninstall io.github.superl3.aurahud.systemcontrol.test
```
Check that the test package is not already installed; never replace it or any
production package. Expected V_PROBE_PASS and ordinary app UID. It does not
change state, request WRITE_SETTINGS, launch a user Activity or capture media.

See [stock-device evidence](../evidence/stock-device/v/V-STOCK-CONTROL.md).

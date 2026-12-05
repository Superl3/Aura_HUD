# V2 — integration contract update

This supplements V-HANDOFF.md; V1 statements about XR actions being
unconditionally unavailable are superseded only for the optional V2 adapter.

Package io.github.superl3.aurahud.systemcontrol, module :system-control.
M3 owns shared settings/app composition; E4 owns AccessibilityService and
companion authorization. V does not declare or enable an accessibility service.

```kotlin
val xr = AndroidAccessibilitySystemActions { currentUserEnabledService() }
val systemControl = SystemControlController(
    AndroidSystemControl(context),
    ControlAuthorization { command -> /* trusted current user/session policy */ false },
    xr,
)
```

The sample is intentionally default-deny; replace false only with actual
current-session authorization and explicit user intent. Do not expose the
backend, service object, arbitrary IDs or authorization callback to AI.
Provide a thread-safe nonblocking authorization predicate; it is evaluated
again on the service main dispatcher before a system action. Service supplier
must return the currently connected user-enabled instance or null.

New SystemCommand.OpenQuickSettings. Existing OpenLauncher and Recenter now
delegate only if an executor is provided. No executor -> NOT_VERIFIED.
Permission not enabled -> PERMISSION_REQUIRED. Firmware mismatch -> NOT_VERIFIED.
Missing/ambiguous/mismatching action -> UNAVAILABLE. Rejected action ->
NOT_CONFIRMED. Accepted -> REQUESTED, never visual success. Recenter and
launcher need a deliberate user command and coordination with X/M3, including
XR reference-space changes; never invoke automatically on an AI tool retry.
Dimming and ArrangePanels remain NOT_VERIFIED, without side effects.
Environment toggle intentionally not exposed.

MediaVolume adds nullable muted and expectedOutputDevices. Device IDs are
ephemeral, predicted output identifiers for the current API query only.
Known expected route change invalidates a write readback. A nonzero requested
volume must not be confirmed when the stream is known muted. App index readback
does not prove USB sound level. No use of speaker gain or AudioTrack route in V.

BrightnessPermission.userSettingsIntent(context) is the standard own-package
special access Intent; only the local UI may launch it. Do not grant access via
ADB, launch permission prompts from AI, or assume a request succeeded.

Test-only APK uses ReadOnlyProbe by default, no mutation. Optional
`-e trial volume` lowers one index and restores if the predicted route is
unchanged. Optional `-e trial recenter` invokes a single system action through
the public UiAutomation test connection on the exact inspected fingerprint.
Do not run the latter without deliberate approval and an idle device, because
it changes the reference origin; there is no exact restoration. Neither
test-only mode is a production authorization mechanism. No test APK left installed.

See evidence/stock-device/v/V2-STOCK-CONTROL.md for observations and remaining
device gates. Product E4 live service connection, actual USB acoustic volume,
ordinary-app brightness write, lens alpha and panel arrangement are not certified.

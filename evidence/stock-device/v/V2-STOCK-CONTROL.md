# V2 — stock Aura control extension

Date: 2026-12-05 KST. Continuation of V1 commit
30dc54e531e098a2edb509ac7b8101922ef13185, PR #21.
Same stock fingerprint and API 34 as V1. Device was in SystemUI Home Space;
no active AuraHUD media service was observed. No production APK replacement,
root, firmware change, accessibility grant, microphone/camera capture, or
Shizuku installation. Test APK installed temporarily and removed.

## 1. V1 remote CI

Push run 47482714517 SUCCESS, PR run 47482736650 FAILURE.
The failed jobs could not resolve OpenXR loader 1.1.65 because Maven Central
returned HTTP 429. Do not classify the PR run as a code/test failure or as
a pass. No shared CI or dependency-version changes made by V2.

## 2. Genuine frame key policy

Read stock key layout and disassembled only local copies of the installed
system jars. Do not redistribute proprietary binaries/disassembly.
The Aura frames-virtual-keyboard key layout binds MACRO_1, MACRO_2 and
volume up/down. The Android 36 SDK constants identify MACRO_1=313,
MACRO_2=314. The stock services.jar SHA256:
b9e3e711ebbcfc32bf5b86343acd6b84a00f41992e9545afc095d3abf1002d55.
The ix-services.jar SHA256:
39f24d4a024d4f31043722186d1b2f724158d34e5fb1c32aa8b90042aa81ddbe.

PhoneWindowManager Macro1KeyRule:
- Short press requests the system's cyclic increase of passthrough dimming.
- Long press requests SystemUI Recenter.
PhoneWindowManager Macro2KeyRule:
- Short press requests all apps.
- Long press requests system Assist.
- Multi-press path requests camera; no camera key injected by V.
The policy also has a distinct adjustable global-dimming path via
XrHeadsetManagerInternal.adjustGlobalDimmingLevel and a SystemUI dimming
path selected by feature flag. XrHeadsetManagerService.LocalService
calls IXrHeadsetHal.setGlobalDimmingLevel. These are system-process paths,
not evidence of ordinary app or shell access.
Vendor QXR library and sxrservice access were denied to shell;
no raw Binder calls, guessed transaction IDs or permission bypass.

Physical key mapping is STATIC_VERIFIED, not a measured wearer trial.
No dimming macro injected because the initial optical alpha/level was not
observable and a verified restoration was impossible. No claim of absolute
dimming control. V1 direct dimming broadcast remains BLOCKED_BY_PERMISSION.
No optical state mutation performed by V2.

## 3. Public accessibility system action route

The stock XrSystemUI.apk (SHA256 c302acd80df3ee448bbaba948ff40b2251175b8e3b71bf90babf91b2c9e5b54d)
registers SystemUI-owned RemoteActions via AccessibilityManager:
- 5: Quick Settings, NavController.show
- 14: All apps, NavController.show
- 21: XR Recenter, TrackingController.recenter
- 22: Environment toggle, not a physical dimming level.
The SDK 36 public action 21 is MENU and 22 is MEDIA_PLAY_PAUSE on generic
Android. Never use either as portable XR action identifiers.
V2 binds launcher and Recenter to the inspected exact firmware fingerprint
plus the advertised runtime action ID and localized installed SystemUI label.
Quick Settings uses the standard action and requires live advertisement.
No environment toggle implementation, no arbitrary action IDs, no permission
grants. E4 supplies the already connected user-enabled AccessibilityService.
No enabled/bound services were present on the test device.

Actual test-only instrumentation using public UiAutomation.performGlobalAction
requested Recenter once in Home Space, no permission adoption or production
accessibility service enabled. At 14:25:58.793:
```
testRecenterRequested=true
XrSystemActions: Broadcast action: SYSTEM_ACTION_XR_RECENTER
TrackingController: Recenter-ing the tracking origin
```
DEVICE_VERIFIED_TEST_AUTOMATION_DISPATCH_AND_HANDLER. This is not proof
the production AccessibilityService adapter is connected or that spatial
alignment was optically verified. Recenter changes reference origin; the prior
reference was not restored. After uninstall: accessibility_enabled=0,
enabled_accessibility_services=null, Home Space, brightness=255, volume=15.
Launcher/Quick Settings registered and implemented conditionally; live action
and wearer verification remain NOT_TESTED. No user app opened.

## 4. USB audio and ordinary application write

14:20:19 shell KEYCODE_VOLUME_DOWN produced AudioService
adjustSuggestedStreamVolume ADJUST_LOWER. Shell music volume 15/15,
settings volume_music_usb_device=15 before/after. This does not establish
which stream the suggested-volume request selected.

Separate ordinary application probe, UID 10217, no special grants:
```
volume=15/15 fixed=false muted=false expectedOutputTypes=[2]
volumeTrial=APPLIED_READBACK observed=14 restored=15
```
AudioService recorded app setStreamVolume index 14 at 14:24:30.522 and
restoration index 15 at 14:24:30.556. Shell after: 15/15, USB persisted 15,
speaker persisted 11, dumpsys selected usb_device(4000).
API AudioDeviceInfo type 2 = built-in speaker. Public
getAudioDevicesForAttributes reports a predicted media output, not actual
AudioTrack route. No audio playback/acoustic measurement was performed.
DEVICE_VERIFIED_APP_VOLUME_INDEX_WRITE_AND_RESTORE, NOT_CONFIRMED_USB_ACOUSTIC.
Do not infer hardware volume from an app index or predicted route.
V2 includes mute state and optional expected media output identities, and
invalidates readback if a known route changes. No retry of the mutation.
P/I own actual player routes and AudioTrack/application gain; do not use
system volume as a substitute for playback volume/gain or echo handling.

## 5. Product integration boundaries

- Optional AndroidAccessibilitySystemActions provider is connected by E4/M3.
  M3 checks explicit foreground intent/consent and session generations;
  the adapter rechecks authorization and service identity on main immediately
  before dispatch. REQUESTED means accepted request, not visual confirmation.
- Absolute lens dimming and panel arrangement remain NOT_VERIFIED.
- BrightnessPermission returns the normal, own-package WRITE_SETTINGS
  management Intent for a deliberate local user UI only. Do not register
  a permission grant/prompt as a model tool. Actual normal-app brightness
  writes remain pending user approval; V1 shell/HAL brightness proof stands.
- V has no production app/transport/XR session/service ownership changes.
- No Shizuku package was found; Shizuku runtime behavior NOT_TESTED.
- No API claim based on SDK compilation alone.

## 6. Final build and probe

Local offline Gradle 9.6.0/JDK 17: testDebugUnitTest, app/phone APK assembly,
system-control AAR and androidTest APK assembly BUILD SUCCESSFUL.
183 tests, 0 failures/errors/skips (21 V tests, 8 added in V2).
One intermediate edit command used an invalid local path; corrected the source
and reran the complete build. No source compilation failure remains.
Final probe APK 3882413 bytes SHA256:
67526ebe5732beecd3471f772be430da75f8a7dd013affb649bfc18416edad5d
Final ordinary app UID 10219: V_PROBE_PASS, xrLabelsAvailable=true,
volumeTrial=APPLIED_READBACK observed=14 restored=15, expectedOutputTypes=[2].
Uninstalled, accessibility_enabled=0, brightness=255, shell volume=15.
Recenter dispatch was exercised on the preceding V2 build; final build adds
label availability check and route-invalidation guard, and confirms the
installed label resources are available. No repeated recenter in final probe.
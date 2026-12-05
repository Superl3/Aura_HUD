# V — stock Aura system control evidence

Date: 2026-12-05, KST. Device Android XR Puck API 34, user/release-keys,
boot flash locked=1, SELinux Enforcing, adb shell uid=2000.
Fingerprint: androidxr/axros/axrpuck:14/UXP4.261012.001.O5/16646113:user/release-keys.
No root, permission grants, firmware changes, arbitrary AI shell execution, or
existing APK replacements. Puck was in SystemUI Home Space during the tests;
no active AuraHUD recording/AI service was observed. Existing worktrees were
not changed. Do not infer all system processes idle from the service checks.

## External provenance

- https://github.com/NegiGao/aura-control at
  c6526bfd42ba7037d2892a1cf4138aa7e1f2267c:
  Android AuraCommands.kt and web/server.py; `su 0` used for SystemUI
  transparency, shortcuts, launcher and several other controls.
- https://github.com/0xrushi/Open-XR-Companion at
  81146f414c21d95ff835d9e7d9024097b646b8d2:
  SystemCommandHandler uses AudioManager, settings, Accessibility and separate
  remote control paths. Independently implemented limited Android API controller;
  no copied remote transport, root commands, or upstream code.

## Reversible device checks

Brightness: shell `settings get system screen_brightness` 255, manual mode 0.
`settings put system screen_brightness 245`, readback 245, then restore 255
and verify 255. XrHeadsetHal log 14:06:57:
- setDisplayBrightness: 97
- setDisplayBrightness: 96
- setDisplayBrightness: 100
- setDisplayBrightness: 100

DEVICE_VERIFIED_SHELL_SETTINGS_AND_HAL_CALL; no photometric measurement.
Normal app mutation still requires user approval and subsequent device test.

Volume: `cmd media_session volume --stream 3 --get` -> 15 in [0..15].
Set 14, immediate get 15. Restore 15. Repeat with set 13, wait 800 ms,
get 15. Restore 15, wait 800 ms, get 15. AudioService STREAM_MUSIC current
device usb_device(4000), streamVolume 15. mUseFixedVolume=false;
mFixedVolumeDevices=0x800,0x200000; mFullVolumeDevices=0x40000,0x40001.
The observed USB device is not listed as fixed/full in that dump; exact
root cause unresolved. NOT_CONFIRMED, no acoustic measurement.

Thermal: shell dumpsys thermalservice current HAL VIRTUAL-SKIN 39.095654 C,
later 38.832207 C, Android Thermal Status 2. This is a virtual sensor estimate,
not measured surface temperature. Do not parse cached temperatures as current.
Normal app PowerManager thermal status verified; degrees not exposed by V API.

Package manager launcher resolution: YouTube XR and Maps 2D resolved.
Maps XR did not resolve MAIN/LAUNCHER. Google search package resolved
SearchActivity, not the Gemini XR Activity. App launch itself NOT_TESTED.
No user app launched, closed, or data modified.

## XR permission boundary

Service discovery confirms IXrHeadsetHal, IXrHeadsetManager,
IXrPassthroughProvider, IQXRAudioService, IQXRSplitService and others.
dumpsys of the first three returned FAILED_TRANSACTION; service check found
the HAL. IQXRAudioService dump yielded no useful data. No blind Binder
transaction numbers, SELinux changes, privileged UID impersonation or bypass.

SystemUI receiver registration and runtime evidence:
- Runtime dumpsys activity broadcasts showed the dimming receiver and
  both keyboard shortcut receivers; launcher/recenter system-actions
  receiver required com.android.systemui.permission.SELF.
- dumpsys package com.android.systemui: SELF protection signature;
  no grant found in com.android.shell.
- Pulled only the installed XrSystemUI.apk to local evidence directory,
  127569746 bytes, SHA256
  c302acd80df3ee448bbaba948ff40b2251175b8e3b71bf90babf91b2c9e5b54d.
  APK and disassembly are not committed or redistributed.
- classes25.dex, PassthroughBroadcastReceiver.registerSetPassthroughDimmingAlphaReceiver:
  registerReceiver(receiver, filter, 4), Android RECEIVER_NOT_EXPORTED.
  onReceive reads PASSTHROUGH_OPACITY default -1.0 and rejects values outside
  [0,1], only valid values invoke setManualPassthroughAlphaLevel.
- XR shell physical keyboard KeyboardShortcutDelegator
  registerKeyboardShortcutBroadcastReceiver also passes flag 4. There is
  a second BroadcastDispatcher registration; its effective access is not
  fully established. Do not claim all shortcut routes are impossible.
- Non-mutating probe at 14:11:38: shell attempted the dimming broadcast with
  invalid sentinel -1.0, which the inspected receiver rejects. ActivityManager
  denied the broadcast before delivery:
  SecurityException: Permission Denial: not allowed to send broadcast
  com.android.systemui.xr.SET_PASSTHROUGH_DIMMING_ALPHA from uid=2000.
  BLOCKED_BY_PERMISSION on this stock build. No actual dimming mutation.
- No Shizuku package/service found; no install or actual Shizuku test.
  Shell-mode Shizuku cannot be presumed to provide the SystemUI signature
  privilege. Root support is not a prerequisite; it is not implemented.

## Actual ordinary-app probe

Gradle 9.6.0/JDK 17, compile/target 36, min34.
First test executor failed because inherited Windows PATH contained an
unmatched quote; fixed only the child-process PATH, no global environment
change. Re-run passed 13 tests (0 failures/errors/skips) and AAR assembly.
Instrumentation APK 3811522 bytes, separate package
io.github.superl3.aurahud.systemcontrol.test. Confirmed package absent,
installed without replacement, invoked read-only Instrumentation and removed.
Observed:
```
V_PROBE_PASS uid=10216 volume=15/15 fixed=false brightness=255 automatic=false canWrite=false thermalStatus=2 brightnessGuard=PERMISSION_REQUIRED
instrument_exit=0
Success [uninstall]
255 [brightness after]
volume is 15 in range [0..15]
```

DEVICE_VERIFIED_APP_READ_AND_PERMISSION_GUARD. No permission grant, real app
mutation, app launch, acoustic/optical measurement, Shizuku, or wearer trial.
The existing HUD and companion APKs were not replaced.

## Full base regression

Local offline Gradle 9.6.0 testDebugUnitTest :app:assembleDebug :phone-companion:assembleDebug: BUILD SUCCESSFUL, 175 tests, 0 failures/errors/skips. Production APKs compiled without V composition; not installed. No product integration or remote CI claim.

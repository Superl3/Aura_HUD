# S5.2 reproducible packaging and installation evidence

2026-12-05. Exact native/Java source revision: f815fb49b5c65effb3768a8af9d64bdc61922777. Separate diagnostic APK; no production module changes.

- Local C++ ARM64 compile using NDK 27.0.12077973 and pinned Khronos OpenXR loader 1.1.65: PASS.
- Java compile against SDK 36: PASS.
- Host `g++ -std=c++17 -Wall -Wextra -Werror run_gate_test.cpp` and executable: PASS.
- Manual D8/aapt2/zipalign packaging: PASS. Combined custom signing/deployment command rejected by tool safety check, so no claim that the original package was upgraded.
- Standard Android Gradle debug signing in separate package, no custom signing key access. AGP 9.5.0, Gradle 9.6.0, JDK 17, compile/target SDK 36, min SDK 34. First manifest merge failed because AGP 9 disallows uses-sdk version declarations in the manifest; removed redundant uses-sdk in this packaging manifest. Subsequent assembleDebug BUILD SUCCESSFUL (35 tasks, 14 executed).
- APK signature verification PASS. SHA-256 376e0d1061a008887885c79b389647e61d22cfc1bbf1a6ece9912aafb15466e7.
- Installed package com.aurahud.stockview.s52, label AuraHUD VIEW S52, version 0.2-s52. adb install Success, pm path confirmed, launch Status ok. Previous diagnostic packages preserved.
- Device was asleep before launch and at subsequent power query. New run token, loader, instance, additive blend selection, session, VIEW space and swapchain creation verified. Session remained IDLE in observed logs; no layer submission or visual retest confirmed. Awake repeated-launch and smoothness remain NOT_TESTED for S5.2.
- No CI claim. No changes to main, firmware, settings or production manifests.

## Build procedure

Compile `../auraview.cpp` against the pinned OpenXR loader and NDK using the command in ../VIEW_EVIDENCE.md, from the exact source revision. Stage the resulting libauraview.so and the loader's arm64 libopenxr_loader.so under `src/main/jniLibs/arm64-v8a/`. Stage `../MainActivity.java` under `src/main/java/com/aurahud/stockview/`. Run `gradle --no-daemon assembleDebug` with SDK 36, Gradle 9.6.0 and JDK 17. The Android plugin signs the debug APK using its standard debug signing configuration. Do not commit staged binaries or keystores. Verify APK signature and checksum before installing. Use the full activity class name com.aurahud.stockview.MainActivity in the new application package. Launch only with the glasses awake and the user stationary. The app automatically ends after its bounded test. Record submission and visual result separately.

## Sanitized first launch

```text
ACTIVITY_RESUME
RUN_BEGIN token=1
LOADER_INIT OK
ACTIVITY_PAUSE
INSTANCE OK runtime=Android XR version=1.0.0
BLEND_SUPPORTED 1
BLEND_SUPPORTED 2
BLEND_SUPPORTED 3
BLEND_SELECTED 2
SESSION OK
VIEW_SPACE OK
SWAPCHAIN OK
STATE 1
```

## Awake visual retest (latest)
DEVICE_VERIFIED: successful same-process awake relaunch (token=3), texture upload, 1158 VIEW layers / 1160 frames, user confirmed satisfactory HUD behavior, STOPPING and loop exit. Earlier asleep-only observation superseded. Full hide timer and long-run/concurrent feature integration NOT_TESTED. See ../S52_VISUAL_EVIDENCE.md.

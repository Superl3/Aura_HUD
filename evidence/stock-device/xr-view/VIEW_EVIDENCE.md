# Native VIEW-relative HUD feasibility probe — 2026-12-05

This is a separate diagnostic, not a change to the production Managed Full Space architecture. Use it only while stationary, with the glasses awake. No privileged permissions, firmware changes, or tracking/capture permissions requested.

## Rationale
Existing S4.1 uses asynchronous 6DoF pose callbacks and per-callback entity transforms. User verified visibility and head following, but reported shaking in darkness. App pose latency, compositor timing, and tracking jitter are possible factors; not isolated. Fixed head-relative content does not require applying world-space translation in application code. The OpenXR VIEW space is designed for small head-locked content, independent of per-frame application pose sampling. This is display-relative rendering, not a claim that the hardware switches to IMU-only 3DoF.

References:
- https://developer.android.com/reference/kotlin/androidx/xr/runtime/DeviceTrackingMode
- https://registry.khronos.org/OpenXR/specs/1.1/man/html/XR_REFERENCE_SPACE_TYPE_VIEW.html
- https://developer.android.com/develop/xr/openxr/get-started

## Build
Local Windows SDK 36 build-tools 36.0.0, min API 34, target API 36, JDK 17, NDK 27.0.12077973, arm64-v8a, C++17, Khronos OpenXR Android loader AAR 1.1.65, requested API 1.0.0. Download pinned AAR from Maven Central: https://repo.maven.apache.org/maven2/org/khronos/openxr/openxr_loader_for_android/1.1.65/openxr_loader_for_android-1.1.65.aar
AAR SHA256: a298c326085b09181c85235fb04d37510939bd30938ed4322c093c09780e8643
Source files compiled with NDK aarch64-linux-android34-clang++ -std=c++17 -O2 -shared -fPIC -static-libstdc++ -I <AAR prefab/modules/headers/include> auraview.cpp -L <AAR jni/arm64-v8a> -lopenxr_loader -lEGL -lGLESv3 -llog. Java compile with android-36/android.jar, d8 --min-api 34, aapt2 link, add classes.dex and both native arm64 libraries, zipalign and local debug signing. Native, Java, dex, APK packaging and signature verification passed.
Original APK SHA256 89cdf32bcf0a8bd3eac1201d7525f93e642f6e447bb1c2e9d87a9709a2f7cf67. Lifecycle revision (current source) APK SHA256 1cba778d97f93cefae96f944a88dcb738750ab1789f3063e4f2b6cd522846dbb. Both installed and launched. First run stopped after transient Activity pause; revised Java logs pause and uses native session lifecycle/deadline and onDestroy stop. No CI or unit tests performed.

## Actual device results
- DEVICE_VERIFIED loader initialization, Android XR runtime 1.0.0 instance, full-space-unmanaged Activity declaration observed by ActivityManager, GLES session creation, VIEW reference space creation, swapchain creation.
- Runtime enumerated opaque=1, additive=2, alpha blend=3. Selected additive=2; no opaque fallback permitted.
- Both runs ended with zero frames. Revised run stayed in XR_SESSION_STATE_IDLE=1 and ended after its 20-second no-focus deadline. System power query after second run returned mWakefulness=Asleep; targeted task evidence indicated isSleeping=true. Sleep is a concrete confounder, not proof of unsupported rendering.
- BLOCKED frame submission in the observed runs, READY/FOCUSED not reached. Visual HUD, smoothness, transparency and successful hide remain NOT_TESTED. Runtime reported swapchain buffer reference count warnings at destruction, requiring review before production use; no long-run leak measurement performed.
- Retest: wake/wear glasses, manually launch "AuraHUD VIEW test". If session becomes focused, a small green AURA | VIEW quad is submitted for up to 30s, then no HUD layer for 10s, then exits. Abort via system back/home. No camera/audio capture. The app does not persistently change system settings. Compare stability with S4.1 under identical lighting while seated. App-only log should show STATE READY=2, FOCUSED=5, TEXTURE_UPLOAD OK, VIEW_LAYER_SUBMITTED, HUD_HIDDEN, END. Treat frame submission and user visual evidence separately.
- Further architecture evaluation is M-owned. The independent probe uses unmanaged Full Space; it is not a drop-in replacement for the managed renderer. Do not merge production changes based solely on this experiment.

## S5.1 — user launch regression and source fix (2026-12-05)
User manually launched the installed lifecycle revision three times while awake and reported immediate disappearance/no HUD. Each run entered READY=2, immediately called xrRequestExitSession successfully, briefly entered SYNCHRONIZED=3 and STOPPING=6, and ended with one frame and zero visible layers. App-side stop flag was process-global, set in onDestroy, and never reset before subsequent launches. Same-process Activity relaunch is consistent with this defect. This supersedes the earlier sleep-only diagnosis for these awake runs. VIEW rendering remains BLOCKED for the installed build, not established as unsupported by the Puck.

Source-only correction: replace persistent boolean with per-Activity RunGate token; cancel only matching generation; submit layers whenever shouldRender permits, independently of input focus; start display timer from first successful layer submission; retain bounded no-visible deadline and record exit reason. Add host regression test for cancellation and stale Activity tokens. Khronos session state requirements: https://registry.khronos.org/OpenXR/specs/1.1/man/html/XrSessionState.html

Sanitized evidence from three awake launches: 
```text
ACTIVITY_RESUME
INSTANCE OK runtime=Android XR version=1.0.0
SESSION OK
VIEW_SPACE OK
SWAPCHAIN OK
STATE 1
STATE 2
REQUEST_EXIT 0
STATE 3
STATE 6
END frames=1 visible=0
ACTIVITY_PAUSE
```
System mWakefulness=Awake at subsequent observation. Native full-device compilation, APK installation, layer submission and visual retest of this source revision are NOT_TESTED. The local patch/build/install command was rejected by the tool safety check; no assumption that it executed. Host regression source added; test execution status must be recorded separately. Do not ask the user to repeat the unchanged installed APK.

## S5.2 — successful visual retest (latest)
Corrected source built, host regression passed, standard debug APK installed as a separate package. User confirmed satisfactory HUD behavior. Awake same-process relaunch submitted 1158 VIEW-relative layers in 1160 frames and stopped normally. Earlier no-frame and stale-stop failures are superseded for this build. See S52_VISUAL_EVIDENCE.md for exact scope, remaining tests and M integration request.

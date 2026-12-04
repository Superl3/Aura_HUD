# S4 — Jetpack XR runtime session evidence

2026-12-05, XREAL Aura + Compute Puck, Android 14 API 34, system UXP4.261012.001.O5. Separate diagnostic package com.aurahud.stockxr; not the production app. Built locally with JDK 17, Gradle 9.6.0, AGP 9.5.0, compile/targetSdk 36, minSdk 34, XR Runtime/SceneCore/ARCore 1.0.0. Official sources inspected. assembleDebug BUILD SUCCESSFUL (36 tasks, 74s); debug APK SHA-256 37a5d622293303194dafbc9cd9f260e3c773187927af7b2688142b5b168d61c9. APK install Success; am start Status ok; Activity Manager xrDesktopMode=full-space-managed.

Sanitized real application log:
```text
SESSION_CREATE SessionCreateSuccess
SCENE_AVAILABLE Scene
PASSTHROUGH_OPACITY 1.0
Session ready. Press Grant permissions / run 45s test.
```

DEVICE_VERIFIED: SDK session creation and SceneCore access on stock OS; passthrough opacity query returned 1.0, not visual confirmation. COMPILED: separate diagnostic implementation for ArDevice SPATIAL pose, Hand tracking, distance-based pinch heuristic, transformed PanelEntity pose and visibility. NOT_TESTED: user permission and actual head/hand samples in S4 package, translation/rotation changes, optical transparency, panel placement/hiding, gesture recognition. S3 grants do not transfer to S4 package. Existing S3 evidence remains unchanged. Unit tests and CI for standalone S4 project not run. No root, private APIs, firmware modification, raw coordinate logging, or APK signing key upload.

Run from this directory using Gradle 9.6.0 and Android SDK 36: gradle --no-daemon assembleDebug. Install the resulting debug APK. User presses Grant permissions / run 45s test and explicitly approves tracking permissions. After 5s, test attempts to display a green head-following panel for 30s (only if tracking and panel available), then hides it for 10s, restores control panel and logs result. Test counts are aggregates; motion amplitude is not a calibrated tracking accuracy measure. If HUD is not visible, report this rather than infer rendering from log. Native XR pose tracking and actual user view remain NOT_TESTED until interaction evidence is collected. Diagnostic is bounded but tracking config stays enabled while its session is active; exit after test. No changes to shared app/Gradle/manifest/modules. M review before merge.

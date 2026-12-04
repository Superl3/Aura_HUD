# S4 / S4.1 — Jetpack XR 1.0.0 device evidence

Stock XREAL Aura + Compute Puck, Android 14 API 34, system build UXP4.261012.001.O5. Separate ordinary diagnostic package com.aurahud.stockxr. JDK 17, Gradle 9.6.0, AGP 9.5.0, compile/targetSdk 36, minSdk 34, XR Runtime/SceneCore/ARCore 1.0.0.

## S4 original
- Local assembleDebug BUILD SUCCESSFUL (36 tasks, 74s), APK SHA-256 37a5d622293303194dafbc9cd9f260e3c773187927af7b2688142b5b168d61c9. Original source in commit d47baa35b13a5dc16f1e9926fcd7c5aa035f22ac.
- Installation and launch successful, ActivityManager xrDesktopMode=full-space-managed.
- SessionCreateSuccess, Scene accessible, currentPassthroughOpacity=1.0 (API value, not proof of optical transparency).
- User granted both HEAD_TRACKING and HAND_TRACKING. HEAD_CONFIG and HAND_CONFIG SessionConfigureSuccess.
- 45-second interactive test: 1900 head states, 1899 TRACKING; maximum displacement relative to first tracked sample 0.9676805 m, quaternion angular difference 102.39352 degrees. DEVICE_VERIFIED ArDevice SPATIAL pose and translation/rotation change, not calibrated accuracy or true physical distance.
- Left hand: 1664/1898 tracked states; right hand: 1518/1898 tracked states. DEVICE_VERIFIED tracking and joint data (thumb/index joint distance computation), pinch heuristic left=1, right=9. No accuracy ground truth or native semantic pinch event claim.
- PanelEntity created; 1899 head-follow pose update calls. HUD enabled/disabled calls made. User reported no green text visible despite moving head and pinching. BLOCKED original HUD visual rendering; head lock and optical transparency not verified.
- Root cause confirmed by actual SceneCore 1.0.0 PanelEntity.kt API source: parent defaults to null, detached entities are invisible. Original diagnostic omitted parent; success of creation and position updates did not imply scene attachment. Diagnostic defect, not evidence of hardware failure.

## S4.1 correction
- Explicit parent=s.scene.activitySpace in PanelEntity.create; transform from perception space to activity space before setPose. Log attachment, pixel/physical size, enabled and alpha. Disable and detach after test, attempt to reset tracking config. No raw joint or pose coordinates logged.
- Local assembleDebug BUILD SUCCESSFUL (16s, 4 executed and 32 up-to-date). Updated APK SHA-256 6e1556a689b2beb070ba3ace551875144832b2fcc0b5e84acf5e4b9c401d0157.
- adb install -r Success; Activity launch Status ok; both tracking permissions remain granted. SessionCreateSuccess, Scene available, currentPassthroughOpacity=1.0. 
- Corrected HUD visibility, head lock, hide and actual optical view: NOT_TESTED pending user interaction. Do not mark DEVICE_VERIFIED merely from the source fix.
- Run: gradle --no-daemon assembleDebug using pinned SDK and Gradle. User presses Grant permissions / run 45s test; 5s setup, 30s green panel, 10s hidden, then control panel restored. Exit afterwards. No root, settings edits, firmware modifications, or raw private media. Project CI and unit tests for standalone diagnostic not executed. M review required before merge.

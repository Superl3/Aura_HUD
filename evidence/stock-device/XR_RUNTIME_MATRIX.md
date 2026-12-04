# XR runtime matrix
- DEVICE_VERIFIED: features android.software.xr.api.openxr=65538, android.software.xr.api.spatial=4, android.hardware.xr.input.hand_tracking.
- DEVICE_VERIFIED: services android.hardware.xr.IXrHeadsetHal/default, android.hardware.xr.IXrHeadsetManager/default, android.hardware.xrpassthrough.IXrPassthroughProvider/default, cpm (IXrRuntimeServer), com.google.xr.IXrCameraService/default. System declaration only.
- DEVICE_VERIFIED: AndroidManifest property android.window.PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED; app launches with ActivityManager xrDesktopMode=full-space-managed and ResumedActivity.
- NOT_TESTED: immersive rendering, passthrough visual transparency, native OpenXR instance/session creation, Jetpack XR session, 6DoF, head-locked content, tracking joint data.
- Official manifest reference: https://developer.android.com/develop/xr/jetpack-xr-sdk/build-immersive
- XR SDK not linked in this diagnostic. No claims of XR API compilation or runtime compatibility.
- DEVICE_VERIFIED: user permission grants for HEAD_TRACKING and HAND_TRACKING in ordinary app. Generic SensorManager callbacks now verified; not equivalent to XR poses or joints.

## S4 interactive result
Supersedes earlier NOT_TESTED statements for Jetpack XR session, ArDevice SPATIAL tracking and hand joint tracking. SessionCreateSuccess, 1899 tracked head states, both hands tracked, pinch distance heuristic. Original panel invisible per user; omitted parent in 1.0.0 PanelEntity factory. S4.1 compiled, installed and launched with explicit ActivitySpace parent. Visual HUD, head-lock and optical transparency still require retest. See xr-s4/S4_SESSION_EVIDENCE.md.

## S4.1 visual retest / VIEW probe
Supersedes S4.1 pending visual follow status: DEVICE_VERIFIED HUD visible and head-following per user; visible shaking/non-smoothness in dark environment remains BLOCKED for smoothness requirement, cause not isolated. Visual hide and optical transparency not explicitly confirmed. Separate native OpenXR VIEW-space probe compiled and installed; instance/session/VIEW space/additive blend/swapchain creation succeeded, but no frame submission while device was asleep. See xr-view/VIEW_EVIDENCE.md. No production architecture change.

## S5.2 visual result (latest)
DEVICE_VERIFIED native Android XR OpenXR 1.0.0 session, VIEW-relative additive quad, first layer submission in VISIBLE state before FOCUSED, 1158 layers / 1160 frames, roughly 72 layer submissions/s in stable interval, user-confirmed satisfactory visual behavior. Same-process relaunch succeeded after the previous idle run; STOPPING reached. Supersedes earlier VIEW rendering BLOCKED status. Timed hide, explicit optical transparency, long-run stability and concurrent production feature integration NOT_TESTED. See xr-view/S52_VISUAL_EVIDENCE.md. Architecture changes remain M-owned.

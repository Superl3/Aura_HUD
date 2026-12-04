# XR runtime matrix
- DEVICE_VERIFIED: features android.software.xr.api.openxr=65538, android.software.xr.api.spatial=4, android.hardware.xr.input.hand_tracking.
- DEVICE_VERIFIED: services android.hardware.xr.IXrHeadsetHal/default, android.hardware.xr.IXrHeadsetManager/default, android.hardware.xrpassthrough.IXrPassthroughProvider/default, cpm (IXrRuntimeServer), com.google.xr.IXrCameraService/default. System declaration only.
- DEVICE_VERIFIED: AndroidManifest property android.window.PROPERTY_XR_ACTIVITY_START_MODE=XR_ACTIVITY_START_MODE_FULL_SPACE_MANAGED; app launches with ActivityManager xrDesktopMode=full-space-managed and ResumedActivity.
- NOT_TESTED: immersive rendering, passthrough visual transparency, native OpenXR instance/session creation, Jetpack XR session, 6DoF, head-locked content, tracking joint data.
- Official manifest reference: https://developer.android.com/develop/xr/jetpack-xr-sdk/build-immersive
- XR SDK not linked in this diagnostic. No claims of XR API compilation or runtime compatibility.
- DEVICE_VERIFIED: user permission grants for HEAD_TRACKING and HAND_TRACKING in ordinary app. Generic SensorManager callbacks now verified; not equivalent to XR poses or joints.

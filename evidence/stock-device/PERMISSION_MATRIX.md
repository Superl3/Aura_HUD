# Permissions
DEVICE_VERIFIED protection levels from dumpsys package android:
android.permission.HEAD_TRACKING, HAND_TRACKING, BLUETOOTH_CONNECT, BLUETOOTH_SCAN: dangerous.
android.permission.CAMERA, RECORD_AUDIO, ACCESS_FINE_LOCATION: dangerous|instant.
com.android.extensions.xr.BODY_TRACKING: dangerous.
android.permission.SCENE_UNDERSTANDING_COARSE, android.permission.SCENE_UNDERSTANDING_FINE: dangerous.
android.permission.XR_TRACKING_IN_BACKGROUND: signature|privileged.
com.android.extensions.xr.ACCESS_XR_OVERLAY_SPACE, CONTROL_INITIAL_TASK_TRANSFORM, MANAGE_AUTO_SPATIALIZATION: signature|privileged.
S3 initial grants CAMERA, RECORD_AUDIO, HEAD_TRACKING, HAND_TRACKING, BLUETOOTH_CONNECT, ACCESS_FINE_LOCATION all false.
DEVICE_VERIFIED interactive grants: CAMERA, RECORD_AUDIO, HEAD_TRACKING, HAND_TRACKING, BLUETOOTH_CONNECT. ACCESS_FINE_LOCATION remains denied. Actual camera/mic access verified; tracking API calls, BLE scan/GATT and location fix NOT_TESTED. No adb pm grant.
BLOCKED: pm list permissions -f threw NullPointerException; alternative dumpsys package android succeeded. This does not indicate permission APIs unavailable.

# Hardware matrix
DEVICE_VERIFIED means only the explicitly scoped observation or API test. NOT_TESTED does not mean unavailable. BLOCKED is limited to a concrete failed operation.
| Feature | Shell / declaration | Ordinary app |
|---|---|---|
| Full Space managed | DEVICE_VERIFIED | DEVICE_VERIFIED: resumed activity xrDesktopMode=full-space-managed |
| Optical transparency | NOT_TESTED | NOT_TESTED: user visual confirmation |
| Head pose / 6DoF | DEVICE_VERIFIED: XR HAL, IMU listed | DEVICE_VERIFIED S4 ArDevice SPATIAL tracking: 1899 tracked states and translation/rotation changes; see xr-s4/S4_SESSION_EVIDENCE.md |
| Head-locked UI | DEVICE_VERIFIED panel creation and pose updates | DEVICE_VERIFIED S4.1 visible head-following panel; S5.2 native VIEW-relative quad visible and subjectively smooth. See xr-view/S52_VISUAL_EVIDENCE.md |
| Hand tracking / pinch | DEVICE_VERIFIED: feature present | DEVICE_VERIFIED S4 both hands tracking/joint access; distance-based pinch heuristic detected 10 transitions; accuracy NOT_TESTED |
| Touchpad | DEVICE_VERIFIED: IQS9150 | DEVICE_VERIFIED: InputDevice enumeration and generic pointer MotionEvent delivery (409 events; exact physical input attribution and gesture mapping NOT_TESTED) |
| IMU | DEVICE_VERIFIED: accel, gyro, rotation vector | DEVICE_VERIFIED registration and 797 callbacks during interactive retest; initial idle 0 callbacks did not reproduce |
| Camera | DEVICE_VERIFIED: Aura HAL | DEVICE_VERIFIED Camera2 enumeration and ID0 frame acquisition twice; image content and sustained capture NOT_TESTED |
| Microphone | DEVICE_VERIFIED: audio policy | DEVICE_VERIFIED PCM acquisition, 16,000 samples, built-in microphone route |
| Speakers | DEVICE_VERIFIED: audio policy | DEVICE_VERIFIED ToneGenerator.startTone returned true; physical audibility NOT_TESTED |
| Electrochromic dimming | NOT_TESTED | NOT_TESTED |
| BLE/GATT | DEVICE_VERIFIED: feature and GATT service | DEVICE_VERIFIED adapter enabled and BLE scanner object obtained; scan/GATT connect NOT_TESTED |
| GPS | DEVICE_VERIFIED provider | DEVICE_VERIFIED provider enumeration/enabled; fix NOT_TESTED |
| Speech recognizer | DEVICE_VERIFIED service | DEVICE_VERIFIED availability and on-device availability; transcription NOT_TESTED |
| Gemini conflicts | NOT_TESTED | NOT_TESTED |

## S4 interactive result
See xr-s4/S4_SESSION_EVIDENCE.md. XR pose and hand joint tracking DEVICE_VERIFIED; original HUD visually BLOCKED, diagnostic scene attachment fixed in S4.1 but corrected visual result NOT_TESTED.

## S4.1 visual retest / VIEW probe
Supersedes S4.1 pending visual follow status: DEVICE_VERIFIED HUD visible and head-following per user; visible shaking/non-smoothness in dark environment remains BLOCKED for smoothness requirement, cause not isolated. Visual hide and optical transparency not explicitly confirmed. Separate native OpenXR VIEW-space probe compiled and installed; instance/session/VIEW space/additive blend/swapchain creation succeeded, but no frame submission while device was asleep. See xr-view/VIEW_EVIDENCE.md. No production architecture change.

## S5.2 visual result (latest)
DEVICE_VERIFIED native VIEW-relative HUD, 1158 submitted layers of 1160 frames, user-confirmed satisfactory visual behavior. Supersedes earlier VIEW rendering BLOCKED status. Explicit optical transparency, timed hide, prolonged operation and combined input/media integration remain NOT_TESTED.

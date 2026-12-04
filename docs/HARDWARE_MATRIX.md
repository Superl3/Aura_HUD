# Hardware support matrix — bootstrap

Evidence labels: DOCUMENTED (official API), COMPILED (actual successful build), DEVICE_VERIFIED (specific Aura + Puck proof), BLOCKED (specific failure), NOT_TESTED. A documented Android API is not proof of the Puck exposing a feature. Track evidence per device/firmware/app SHA; update only after actual test.

| Capability | API basis | Aura + Puck status | Fallback |
|---|---|---|---|
| Managed Full Space | Jetpack XR manifest / SceneCore | NOT_TESTED | explicit 2D mock harness |
| Optical transparency / HIDDEN | SceneCore environment and entity control | NOT_TESTED | no claimed XR HUD until verified |
| Head pose | XR Runtime/SceneCore/ARCore | NOT_TESTED | no head gesture, manual input |
| Puck touchpad | Android input events; mapping unknown | NOT_TESTED | key/tap |
| Hand tracking | ARCore for Jetpack XR | NOT_TESTED | touchpad |
| Microphone | Android audio / runtime permission | NOT_TESTED | typed input |
| Camera | Camera2 availability/permission; exposure unknown | NOT_TESTED | disable camera feature |
| Notification relay | Android NotificationListenerService on phone | NOT_TESTED | disabled, local dashboard |
| Companion transport | standard Android network/Bluetooth APIs | NOT_TESTED | standalone mode |
| Voice/translation/AI | provider-dependent | NOT_TESTED | clearly labeled fake/offline text |

SDK basis DOCUMENTED for Android XR Runtime, SceneCore and ARCore stable 1.0.0; official links in BASELINE_RESEARCH.md. Build status recorded by exact SHA's CI, not this static matrix. Do not extrapolate phone-direct failures from S3XRealOneProTool to Puck. Require concrete capability checks and explicit runtime permissions.

# Hardware support matrix — integration review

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

## S evidence and new-module limits — 2026-12-05

The bootstrap table above records the original unverified production status. S's later diagnostic observations are scoped below and do not certify A–E implementations. Stock Puck is Android 14 / API 34; compile/target remain 36 and Puck min 34.

| Path | Actual S evidence | New integrated feature status |
|---|---|---|
| Native VIEW quad | S5.2: visible, user reported satisfactory smoothness, 1158 submitted layers / 1160 frames | A compiles and host policy tests pass; app still MOCK; visual/lifecycle/optical hide NOT_TESTED |
| Managed tracking | S4: tracked ArDevice pose and hand joints; S4.1 attached panel visible but shaking in darkness | B managed adapters compiled; native same-session bridge missing; new code NOT_TESTED |
| Touchpad | Generic MotionEvents delivered; physical attribution and mappings unverified | B mapping opt-in only; physical mapping NOT_TESTED |
| Audio | 16000 PCM samples at requested 16kHz mono | B capture teardown race corrected; B/D shared microphone composition remains pending; recognizer language/route/coexistence NOT_TESTED |
| Camera | Camera2 IDs 0/1/11 enumerated; ID0 one YUV frame acquired twice | B sustained capture/conversion/color/permission loss NOT_TESTED |
| Speech | Normal and on-device recognizer availability returned true | Real Korean/English speech, offline models and new callback lifecycle NOT_TESTED |
| Companion | S obtained BLE adapter/scanner only; no transport evidence | E uses Wi-Fi/TLS/NSD; reconnect defects open; no device pairing evidence |
| Translation | None | Default backend unavailable; optional backend excluded from default build |

Source: evidence/stock-device/DEVICE_BASELINE.md, CAMERA_AUDIO_MATRIX.md, INPUT_EVENT_MATRIX.md, PERMISSION_MATRIX.md, xr-s4/S4_SESSION_EVIDENCE.md and xr-view/S52_VISUAL_EVIDENCE.md. See M review for fallback and capability-state defects.

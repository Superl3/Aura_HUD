# S5.2 — awake user visual verification, 2026-12-05

Source revision f815fb49b5c65effb3768a8af9d64bdc61922777; packaging evidence revision 7fc23fd784499cf1896ca1b7a1087af070057d26; installed diagnostic com.aurahud.stockview.s52, version 0.2-s52. APK SHA-256 376e0d1061a008887885c79b389647e61d22cfc1bbf1a6ece9912aafb15466e7.

User feedback on the corrected VIEW HUD: "지금은 완벽해." ("Now it is perfect.") In context this confirms successful visible, satisfactory head-relative HUD behavior and subjective smoothness, after the earlier shaking and immediate-exit failures. No instrumented jitter or optical measurements; lighting was not controlled.

Sanitized app log from the awake relaunch, same process as the previous idle run:
```text
ACTIVITY_RESUME
RUN_BEGIN token=3
LOADER_INIT OK
INSTANCE OK runtime=Android XR version=1.0.0
BLEND_SUPPORTED 1
BLEND_SUPPORTED 2
BLEND_SUPPORTED 3
BLEND_SELECTED 2
SESSION OK
VIEW_SPACE OK
SWAPCHAIN OK
STATE 1
STATE 2
STATE 3
STATE 4
TEXTURE_UPLOAD OK
TEST_BEGIN VIEW relative quad
VIEW_LAYER_SUBMITTED count=1
STATE 5
VIEW_LAYER_SUBMITTED count=300
VIEW_LAYER_SUBMITTED count=600
VIEW_LAYER_SUBMITTED count=900
ACTIVITY_PAUSE
STATE 4
STATE 3
STATE 6
END frames=1160 visible=1158
```

First layer submitted at 02:12:14.155 KST, last aggregate END at 02:12:30.235 KST. Submission checkpoints 300/600/900 at 02:12:18.319 / 02:12:22.486 / 02:12:26.652; approximately 72 submitted layers/s in this interval. These are app submission counts, not independently measured displayed FPS, latency, or jitter. Wakefulness observed Awake. STOPPING reached and native loop ended. No immediate REQUEST_EXIT regression on this awake same-process relaunch.

DEVICE_VERIFIED: native VIEW-relative quad submission with additive blend, visible head-relative HUD and subjective smoothness, one successful same-process relaunch after idle. COMPILED and host regression PASS for this source revision. NOT_TESTED: full 30s automatic hide and 10s hidden interval (session stopped before timer); explicit optical see-through/occlusion check; prolonged stability, multiple awake relaunches, concurrent hand/head tracking and microphone/camera in this same OpenXR session, input mapping and production integration. No CI success asserted. Prior blocked runs remain historical evidence, not a current failure of the tested S5.2 path.

## M integration request
Prefer the verified native VIEW-relative layer path as the leading everyday HUD renderer candidate. Keep the S4.1 managed SceneCore implementation as a fallback; do not infer that an IMU-only hardware mode was enabled. The tested native probe uses unmanaged Full Space. M must review any change from the current managed architecture and coordinate A/B: use one appropriate session owner, preserve optical see-through, evaluate hand/pose input and lifecycle/camera/audio coexistence, implement hidden-by-default and repeatable reveal/hide, and test actual device and CI before merging. Do not modify shared production interfaces or manifest in the S evidence branch.

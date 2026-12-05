# X ? awake stock Puck device capability and submission evidence

Date: 2026-12-05 local time. Exact source: 4a46ea921e43217d478b7675cf82885cdc115d43.
Probe package com.aurahud.stockx, standalone APK SHA256 verified on device:
98151817a17aac8a42b1efd147a3f9d4175c69649cbead5cfa63edd1035e043a.
The source Puck APK and standalone probe contained identical native renderer
(54f419ab417bc9341d7386a3597c7bad72acc383fee70ba152d67a9418f0c3f6)
and loader (49a3cb45735a23e596711ba3127e407cd34a0ce2ed09dbd4f1d1839006b96d0f).
These are local exact-head reproducible builds, not CI APK hashes.
Device Android XR Puck / Aura; runtime Android XR 1.0.0.
No replacement of production APK, concurrent second XR session, permission bypass,
camera or audio collection. Only the distinct probe package was restarted.

## Inventory (PID 18493, 13:38:43?13:38:55)

- 99 extension names advertised. All 99 preserved in extensions.tsv with runtime
  versions; 86 exact name strings occur in the extracted pinned 1.1.65 headers,
  13 do not. Name match is not proof of compiled symbol support or enabled usage.
- Enabled only XR_KHR_android_create_instance, XR_KHR_opengl_es_enable,
  XR_EXT_hand_tracking. Actual XR system reports position=1, orientation=1,
  hands=1, maxLayerCount=16, maxSwapchain=16384x16384.
- PRIMARY_STEREO (2), fovMutable=1; two views, each recommended/max 1920x1200,
  samples recommended/max 2. These are runtime image properties, not optical FOV.
- Reference spaces 1 VIEW, 2 LOCAL, 3 STAGE advertised; actual VIEW/LOCAL use.
- Blend modes 1 OPAQUE, 2 ADDITIVE, 3 ALPHA_BLEND; ADDITIVE selected.
- 36 swapchain formats; GL_RGBA8 (0x8058) selected, four 1024x512 images.
- Eight core Action System functions resolved (success/non-null). No action
  binding, attached action set, hand interaction or gaze data exercised.
- Reached FOCUSED, requested exit, STOPPING and END result=0. 858 frame
  iterations, zero layers and zero uploads, no tracking requested.

## Visible/hide (PID 18710, 13:39:16?13:39:41)

Synthetic border, show=true, tracking=false. Normal teardown confirmed.
1802 frame iterations, 862 layer submissions, one texture upload. HIDE logged
13:39:28.793; subsequent complete 300-frame windows each submitted zero layers.
No physical visual quality/optics confirmation from wearer in this test.

| Worker elapsed timing (us) | Hidden inventory | Visible + hidden trial |
|---|---:|---:|
| Predicted display period, weighted mean | 13878.91 | 13883.67 |
| xrWaitFrame mean | 13601.96 | 13551.60 |
| xrBeginFrame mean | 13.35 | 12.50 |
| tracking phase mean (no tracking requested) | 43.25 | 45.95 |
| xrEndFrame mean | 198.20 | 257.24 |
| tracking max | 96 | 220 |
| upload max (one upload) | 0 | 1345 |
| end max | 2482 | 2305 |

Mean of reported integer-us window means weighted by frame counts; not
cycle counters, GPU timestamps, actual display FPS or proof of improved
performance against baseline. Steady-state predicted period 13888 us (~72 Hz).
Thermal snapshots report status 0 before/after and frame_temp_ntc0 47.5 -> 47.9,
ntc1 38.7 -> 39.3 C; sensor placement/accuracy not established. Short uncontrolled
trial does not establish steady-state heat or recording/AI coexistence.

## Optional capability gates

Advertised with matching pinned header name: eye gaze, Android eye tracking,
EXT hand interaction/palm pose/data source, FB hand tracking aim/mesh,
EXT spatial anchor, Android spatial anchor space and scene meshing,
KHR cylinder/depth, Android passthrough mesh/state, Android performance metrics,
FB display refresh rate, EXT performance settings.
Advertised but exact name absent from pinned headers: Android depth texture,
global passthrough dimming, Android hand mesh and EXT body tracking among others.
Do not add guessed typedefs, extension names, structures or function bindings.
The runtime's shared extension advertisement is not a per-device support guarantee.
No optional extension enabled or permissions requested in the two completed runs.

Full-joint trial requested separately; at capture the system permission
dialog was foreground, HEAD_TRACKING and HAND_TRACKING not granted.
No full-joint validity result yet. No automatic permission grant.
P/I simultaneous recording/AI load, real gesture success, optical FOV and
optional feature-specific use remain NOT_TESTED. See X-HANDOFF and U/M3 gates.

## Permission UI correction (follow-up)

The wearer reported the permission prompt invisible. Activity/window dumpsys
showed GrantPermissionsActivity focused inside a full-space-unmanaged task,
both tracking permissions denied. A later inventory-only worker remained
unfocused (862 frames, zero layers, normal end); no joint claim.

Probe v0.2-x-home-permissions introduces an ordinary Home Space PermissionActivity,
with separate user-initiated head/hand system dialogs and a test-start button
enabled only when both are granted. A tracking request with missing permissions
redirects without starting a native worker; the worker also checks resumed state
and permissions before startup. No automatic grant. Production renderer, loader
and main app unchanged.

Standalone local build successful. Installed v0.2 APK SHA256:
3b1946b81e8094fad156e28b429d8a97f8fffe5c87d58313edfbbb93a04d0e2b.
Native renderer/loader hashes match the earlier verified values exactly.
At 13:44:19 the separate PermissionActivity resumed in home-space, both permissions
denied; 13:44:25 resumed with head=true, hand=false (confirmed via dumpsys).
This verifies the head permission flow; full-hand grant and joint trial still pending
at this observation. The previous v0.1 capability/submission logs remain valid.

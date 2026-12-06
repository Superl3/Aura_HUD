# S6 initial Puck test (partial)

Code SHA 2c03594a6dd785a219a139d9362e1ac0977910ff; Puck APK SHA-256 3cfd2d684c0847d5aa8858524bc49cc91313a7d8a253f1305bcbf178cfa290fb.
Installed APK hash matched. Stock axrpuck Android 14 / API34. No root, firmware changes or app data removal.

- First attempts while asleep: activity launched, no usable visible-session evidence.
- Awake: BLEND_SELECTED 2; TRACKING_SUPPORT head=1 hand=1; SESSION_READY_FOR_EVENTS; STATE 1/2/3/4/5.
- ADB deliberate key events and ControlsActivity dashboard button tested. ControlsActivity home-space resumed and returned to native MainActivity.
- Same-process session ended normally: STATE 3, STATE 6, END frames=6598 layers=2060 uploads=6.
- New same-process session, no reveal input: END frames=97 layers=0 uploads=0. Hidden start and bounded reentry verified.
- HEAD_TRACKING and HAND_TRACKING initially not granted, subsequently granted via normal permission flow. CAMERA and RECORD_AUDIO remain not granted.
- Real head/hand sample validity, physical input attribution, optical visibility/readability/smoothness, 15-second exact hide timing, Managed fallback, speech, phone link and extended stability remain unverified. No DEVICE_VERIFIED claim beyond the specific log-backed checks above.
- Push CI 47425069868 and PR CI 47425082741 succeeded on documentation follow-up 063e44eedbfe2d735ab8c7f46038de2a2b20d28a; device tested the preserved earlier local default build.

User confirmed clear text, natural head following, transparent background with no black rectangle. Subjective optical checks DEVICE_VERIFIED on the exact original APK; no measured latency or FPS claim. Physical gestures remain unverified.

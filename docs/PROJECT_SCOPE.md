# AuraHUD scope

Target: XREAL Aura + Compute Puck independently running an Android XR Full Space app, with Native OpenXR VIEW-relative rendering as the primary path and an explicitly selected Managed SceneCore fallback. Preserve optical see-through; hide HUD content by default, reveal simple information on intentional input, return to hidden. Korean and English. Use real hardware only where supported; optional phone companion for capabilities requiring phone access. Initial power optimization is not a gate.

In: dashboard, notifications, memo, teleprompter, voice, translation, Conversate (live transcript), AI assistant; head pose, touchpad, hand tracking, mic/camera access as available.

Out: DeX/phone direct modes, OS/launcher, global overlay, complex 3D mapping, proprietary model training, root, firmware edits, guessed private commands, intrusive permission workarounds.

The bootstrap is a 2D MOCK harness, not device-verified optical HUD. No camera, mic, notification or network access occurs until explicit feature integration and consent. No raw conversation, camera, notification, API keys or credentials committed. Avoid logging user content even in debug. In public repository only sanitized evidence.

## A–E integration review stage

S evidence validates specific diagnostic behavior only. The combined review build still opens the MOCK Puck harness; it is not the finished daily-use HUD. No production device gate has passed. Translation is unavailable in the default build, Conversate is bounded manual utterances, and local summary means excerpts. These limitations must remain visible until implementation and device verification close them. See docs/reviews/2026-12-05_M_INTEGRATION_REVIEW.md.

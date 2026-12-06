# Architecture

One Puck app and one optional companion APK. Eight modules:
- app: M composition, lifecycle, manifest, consent orchestration.
- core-contract: M plain Kotlin DTOs, provider interfaces, reducer and deterministic fakes; Android library packaging but no Android/XR imports.
- hud-renderer: A Native OpenXR VIEW-relative quad is the intended primary path; explicitly selected Managed SceneCore is the fallback. HudHost remains the integration entry point.
- hardware: B capabilities, head pose, input normalization, camera/microphone, lifecycle and fail-closed handling.
- feature-utility: C dashboard, notifications, memo, teleprompter.
- feature-assistant: D speech, translation, Conversate and assistant providers.
- companion-transport: E Puck-side authenticated transport.
- phone-companion: E optional Android phone app, separate application ID.

Dependencies: app -> all Puck modules; each feature/renderer/hardware/transport -> core-contract; phone-companion -> core-contract only. No feature-to-feature dependencies. No independent XR session per module: M coordinates a single Activity-scoped session and lifecycle with A/B. Request any cross-module wiring/permissions changes from M. No auto enabling opaque environment or capture; hide and stop features on lifecycle/disconnect/permission loss. Handle device/remote failure without process death.

No extra abstraction framework. Kotlin Flow for cancellable streams; suspend for one-shot calls. Fakes explicitly MOCK. No private APIs or phone direct USB protocol in the initial app.

## Current integration status — 2026-12-05

The S baseline is main `3ced939706acd3290df41852f1654d7c6235e115`. The A–E review branch combines modules but the current `app/MainActivity` still selects the MOCK host and the production manifest still declares managed Full Space. A successful combined APK build does not enable the real feature flow.

The production composition must select an unmanaged Native activity and retain the native lease through complete XR teardown. A distinct managed activity may be launched only after native teardown. No second session is permitted for B tracking. A native frame hook, LOCAL-relative tracked head/hand samples, permission handling and timestamp mapping remain unimplemented.

C/M will arbitrate semantic input, menu selection, feature ownership and idle hiding; A must support presentation-only operation before this is wired. D owns a bounded speech utterance and clears on hide/pause/feature exit. M owns microphone exclusion across B/D, user consent, typed fallback, external request preview and cancellation. E is disabled until explicit pairing; C clears connection-scoped notification state and accepts memo/script imports only through user review. E reconnect lifetime defects are outstanding.

[Integration review](reviews/2026-12-05_M_INTEGRATION_REVIEW.md) distinguishes module defects from this composition work.

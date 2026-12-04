# Architecture

One Puck app and one optional companion APK. Eight modules:
- app: M composition, lifecycle, manifest, consent orchestration.
- core-contract: M plain Kotlin DTOs, provider interfaces, reducer and deterministic fakes; Android library packaging but no Android/XR imports.
- hud-renderer: A managed Full Space, small transparent HUD, hidden/show behavior; HudHost is the current integration entry point.
- hardware: B capabilities, head pose, input normalization, camera/microphone, lifecycle and fail-closed handling.
- feature-utility: C dashboard, notifications, memo, teleprompter.
- feature-assistant: D speech, translation, Conversate and assistant providers.
- companion-transport: E Puck-side authenticated transport.
- phone-companion: E optional Android phone app, separate application ID.

Dependencies: app -> all Puck modules; each feature/renderer/hardware/transport -> core-contract; phone-companion -> core-contract only. No feature-to-feature dependencies. No independent XR session per module: M coordinates a single Activity-scoped session and lifecycle with A/B. Request any cross-module wiring/permissions changes from M. No auto enabling opaque environment or capture; hide and stop features on lifecycle/disconnect/permission loss. Handle device/remote failure without process death.

No extra abstraction framework. Kotlin Flow for cancellable streams; suspend for one-shot calls. Fakes explicitly MOCK. No private APIs or phone direct USB protocol in the initial app.

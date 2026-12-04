# SDK selection and reuse review — 2026-12-05

Android Developers official documentation:
- XR Runtime stable 1.0.0 (2026-10-21): https://developer.android.com/jetpack/androidx/releases/xr-runtime
- SceneCore stable 1.0.0: https://developer.android.com/jetpack/androidx/releases/xr-scenecore
- ARCore stable 1.0.0: https://developer.android.com/jetpack/androidx/releases/xr-arcore
- XR SDK setup: https://developer.android.com/develop/xr/jetpack-xr-sdk/set-up-sdk (latest setup examples may use 1.1 alpha; stable 1.0.0 chosen to avoid contract churn).
- Managed Full Space manifest: https://developer.android.com/develop/xr/jetpack-xr-sdk/build-immersive
- Session.create is suspend, lifecycle-scoped, avoid main-thread disk IO: https://developer.android.com/reference/kotlin/androidx/xr/runtime/Session
- AGP 9.5.0 / Gradle 9.6.0 / build tools 36.0.0 / JDK 17: https://developer.android.com/build/releases/agp-9-5-0-release-notes
- Built-in KGP 2.2.10 for AGP 9.0–9.5: https://developer.android.com/build/migrate-to-built-in-kotlin
- SDK 37 compile support: https://developer.android.com/build/releases/about-agp and https://developer.android.com/about/versions/17/setup-sdk
- Activity 1.12.4: https://developer.android.com/jetpack/androidx/releases/activity
- Coroutines 1.10.2: https://github.com/Kotlin/kotlinx.coroutines/releases/tag/1.10.2

compileSdk 37; targetSdk 36 deliberately conservative runtime target; Puck min 34, phone/shared min 28. These are documented selection, not yet compiled or device verified. No Compose XR/3D engine/NDK introduced. All libraries pinned via catalog. Gradle installed by CI (wrapper not committed yet). A/B must verify actual supported APIs and shared session lifecycle.

Existing repository review (read only):
- Superl3/S3XRealOneProTool main README, xreal-hand-mouse/app/build.gradle.kts, docs/MANUAL_DEX_ZONE_PICKER.md, repo code search for Puck (docs at 777ffdd252a0d65b34508c0fb4e72be8cd1edb2f). Apache-2.0 fork of Eye Tools; current direct-host scope explicitly excludes Puck. Reuse candidates: permission/lifecycle cleanup, semantic input mapping and cancel/revalidate transaction tests, localization. Candidate code paths identified by camera research docs: capture/GlassesConnection.kt, capture/AuraCameraPolicy.kt, capture/AuraControlResearchActivity.kt. Do NOT port raw USB control, Shizuku/DeX window handling, MediaPipe or libyuv dependencies merely because present. Puck camera uses documented Android XR/Camera2 capability discovery; no extrapolation of direct-host TCP failures. No code copied at baseline; before reuse read source, verify compatibility and preserve licenses/NOTICE.
- Search of Superl3 public repos for Puck yielded no distinct Puck-named repo; owner repo listing reviewed. Private/unindexed or differently named repos not excluded. Puck network project reuse therefore not confirmed. E should assess existing pairing/transport only from verified source, never copy credentials or rely on unverified ports.
- Prior upstream review in Eye Tools points to Pocket XR, MultiSet camera sample, Aura Control and Unbound Launcher as research leads, not device evidence. No external implementation adopted.

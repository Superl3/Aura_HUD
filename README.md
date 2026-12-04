# AuraHUD

Independent, normally hidden HUD for XREAL Aura + Compute Puck. Managed Android XR Full Space, optical see-through, Korean and English. Not a launcher, DeX utility, system overlay or firmware mod.

**Bootstrap:** the app currently renders a clearly labeled 2D mock harness, not an operational XR HUD. No real sensor or network access is enabled. All Aura/Puck capability claims require device evidence.

- [Scope](docs/PROJECT_SCOPE.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Module contracts](docs/MODULE_CONTRACTS.md)
- [Hardware matrix](docs/HARDWARE_MATRIX.md)
- [Parallel development](docs/DEVELOPMENT_SESSIONS.md)
- [Integration test plan](docs/INTEGRATION_TEST_PLAN.md)
- [SDK selection and reuse review](docs/BASELINE_RESEARCH.md)

## Build

JDK 17, Gradle 9.6.0, Android SDK platform 37, build-tools 36.0.0. Use the pinned Gradle installation (the wrapper is not included yet). AGP 9.5.0 provides built-in Kotlin.

```sh
gradle --no-daemon testDebugUnitTest :app:assembleDebug :phone-companion:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n io.github.superl3.aurahud/.MainActivity
```

CI builds separate debug APKs for Puck and phone. Debug signatures may differ between build machines; do not uninstall an existing app with data without consent. See the exact commit's Actions run for results. No secrets or real user data may enter this public repository.

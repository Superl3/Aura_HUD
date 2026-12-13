# AuraHUD

Independent, normally hidden HUD for XREAL Aura + Compute Puck. Native OpenXR (Managed explicit fallback), optical see-through, Korean and English. Not a launcher, DeX utility, system overlay or firmware mod.

**Canonical development branch: main.** This consolidated tree contains the complete integrated M3 media/AI/companion and R2-R4 remediation history, including the original failed S7 diagnostic and its subsequent passing retests. It is a development and acceptance baseline, **not a production release**.

## Start here

- [Korean field guide and batch diagnostics for Aura + Puck](tools/aura-lab/README.md) — isolated experimental tools and a separate Flat APK. These runs do not count as S7 acceptance.

- [S7 - current acceptance status and next tests](S7.md): Stage 0 and paired installation/non-capture checks passed on the pinned R4 candidate. Actual camera/mic capture, provider and phone payloads, sustained use and wearer acceptance remain open. Do not repeat already verified scenarios unless identity or relevant code changes.
- [Consolidation provenance](docs/integration/MAIN-BASELINE.md): exact source, audit, CI, APK and test evidence. Previous branches and PRs are historical inputs, not parallel development targets.
- [Latest S7 device checkpoint](evidence/stock-device/s7/S7-STAGE1-R4.md) and [R4 standalone retest](evidence/stock-device/s7/S7-R4-01-RETEST.md).
- [R4 acceptance](docs/audit/R4-ACCEPTANCE.md), [independent R4 review](docs/reviews/R4-TARGETED-INDEPENDENT-REVIEW.md), [initial failed S7 diagnostic (historical)](evidence/stock-device/s7/S7-FINAL.md).

Pinned production code SHA: `6ca1f5d20e5a03a3d2efc33a10cc261bc775484e`. Exact R4 [push CI](https://github.com/Superl3/Aura_HUD/actions/runs/47553467321) and [PR CI](https://github.com/Superl3/Aura_HUD/actions/runs/47553517995) passed 409/409 unit tests and 104/104 repeated Linux network cases; the latest device checkpoint commit [CI](https://github.com/Superl3/Aura_HUD/actions/runs/47556737012) also passed. These are historical evidence on exact commits, not automatic proof for later changes.

## Build

JDK 17, pinned Gradle 9.6.0 wrapper, Android SDK 36/build-tools 36.0.0, NDK 27.0.12077973 and Linux NDK 29.0.14206865 for the pinned HEV native build, CMake 3.22.1. Follow the repository's [Android CI](.github/workflows/android-ci.yml) for the exact clean build and validation order. From the repository root on a configured Linux host:

```sh
python3 tools/ci/hev_provenance.py build
./gradlew --no-daemon --stacktrace testDebugUnitTest :app:assembleDebug :phone-companion:assembleDebug
python3 tools/ci/hev_provenance.py verify-apk --apk app/build/outputs/apk/debug/app-debug.apk
```

CI builds separate Puck and Phone debug APKs. Do not overwrite installed data with an incompatible ephemeral CI signer, downgrade or uninstall. Use the existing explicit test-signing profile only with an operator-approved compatible key and independently checked public certificate. The historic signed-pair hashes are recorded in [R4 APK evidence](docs/audit/R4-ACCEPTANCE-APK.json); local artifact paths in historical reports may not exist on another host. No keys, credentials or private raw media in this public repository.

## Historical design and review archive

The following documents describe earlier milestones, not current acceptance gates: [Scope](docs/PROJECT_SCOPE.md), [Architecture](docs/ARCHITECTURE.md), [Module contracts](docs/MODULE_CONTRACTS.md), [Hardware matrix](docs/HARDWARE_MATRIX.md), [Parallel development](docs/DEVELOPMENT_SESSIONS.md), [Integration test plan](docs/INTEGRATION_TEST_PLAN.md), [SDK reuse research](docs/BASELINE_RESEARCH.md), [R2 audit](AUDIT.md), [R2 remediation](REMEDIATION.md), [R3 review](R3-REVIEW.md), [R3 remediation](R3-REMEDIATION.md). Use the current S7 entry point for ongoing work; preserve original audit reports and exact source pins.

# AuraHUD

**R4 acceptance candidate:** Start with [S7.md](S7.md) and [R4 acceptance](docs/audit/R4-ACCEPTANCE.md). R4 audit and reviewed S7 media correction integrated; focused standalone media diagnostic passed on Puck. Exact production CI passed and local test-signed paired artifacts were built; current device compatibility and approved physical tests remain. Older R3/R2 entrypoints are historical.

**R3 integrated review / S7 HOLD:** Start with [S7.md](S7.md) and [R3 integrated handoff](docs/audit/R3-INTEGRATION-HANDOFF.md). All four R3 repair lanes are integrated. This is not yet a release or approved full device candidate. Older audit/remediation instructions are historical.

**R3 remediation intake / S7 HOLD:** Start with [R3-REMEDIATION.md](R3-REMEDIATION.md). The independently reviewed f626eaa source is preserved in the prior branch; this branch adds the independent report and targeted RM repairs, not a release or device candidate.

**R2 integrated review / S7 HOLD:** Start with [R3-REVIEW.md](R3-REVIEW.md) and [integrated evidence](docs/audit/R2-INTEGRATION-HANDOFF.md). The complete five-lane repair tree is here. Earlier audit/remediation entrypoints are historical. No device installation or release is approved by this snapshot.

Independent, normally hidden HUD for XREAL Aura + Compute Puck. Native OpenXR (Managed explicit fallback), optical see-through, Korean and English. Not a launcher, DeX utility, system overlay or firmware mod.

**R2 remediation intake (HOLD):** Start with [REMEDIATION.md](REMEDIATION.md), which contains the independent audit, issue assignments and gates. The following describes the frozen source baseline; no repairs are implied by this intake.

**R2 frozen review snapshot (not a release):** Start with [AUDIT.md](AUDIT.md), not the historical bootstrap specifications below. This tree contains the integrated M3 media/AI implementation, N10 connectivity, and Product UI. The historical design documents are background only. Build and device evidence is scoped to exact commits and APKs; see the audit status matrix. Do not install this review snapshot or merge it into main for an audit.

- [Scope](docs/PROJECT_SCOPE.md)
- [Architecture](docs/ARCHITECTURE.md)
- [Module contracts](docs/MODULE_CONTRACTS.md)
- [Hardware matrix](docs/HARDWARE_MATRIX.md)
- [Parallel development](docs/DEVELOPMENT_SESSIONS.md)
- [Integration test plan](docs/INTEGRATION_TEST_PLAN.md)
- [SDK selection and reuse review](docs/BASELINE_RESEARCH.md)

## Build

JDK 17, Gradle 9.6.0, Android SDK platform 36, build-tools 36.0.0. Use the pinned Gradle installation (the wrapper is not included yet). AGP 9.5.0 provides built-in Kotlin.

```sh
gradle --no-daemon testDebugUnitTest :app:assembleDebug :phone-companion:assembleDebug
```

CI builds separate debug APKs for Puck and phone. Debug signatures may differ between build machines; do not uninstall an existing app with data without consent. See the exact commit's Actions run for results. No secrets or real user data may enter this public repository.

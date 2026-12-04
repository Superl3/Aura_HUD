# Parallel session instructions

Repository: Superl3/Aura_HUD (not AuraHUD without underscore). M publishes the exact initial main BASE_SHA externally after checking CI. No branch starts from an invented SHA. Fetch latest main, compare expected baseline, branch from the published commit, no force push. Proposed ownership and branches:

| Session | Branch | Owned paths | Deliverable |
|---|---|---|---|
| A | feature/hud-renderer | hud-renderer/ | Native VIEW HUD, explicit Managed fallback, hidden/show, renderer tests |
| B | feature/hardware | hardware/ | capability probes, head/input/audio/camera, no speculative APIs |
| C | feature/utility | feature-utility/ | dashboard, notification display, memo, teleprompter |
| D | feature/assistant | feature-assistant/ | speech, translation, Conversate, AI |
| E | feature/companion | companion-transport/, phone-companion/ | authenticated pairing/transport, phone permission and data minimization |
| M | main / integration branches | app/, core-contract/, root Gradle, CI, docs/ | integration, permission and version alignment |

M owns shared files including version catalog, app Manifest, app entrypoint, core-contract and shared docs. Library build/manifest changes affecting shared permissions or dependency versions require M request; otherwise module-local source/tests are owned by its session. Sessions must use fake providers and no dependencies on unfinished modules. Own module README/evidence under its directory; request M documentation changes. Do not alter previous projects. No real keys or sensitive payloads. No unapproved firmware/root/system edits.

Each session: read six docs plus BASELINE_RESEARCH, inspect actual remote base, implement, run relevant Gradle testDebugUnitTest and assembleDebug, open PR to main, provide changed files/commit/PR/CI status/device evidence or specific blockers and required integration changes. Tests not run are NOT_TESTED. Required M merge checks: ownership diff, ABI, dependencies, permission/manifest, Gradle/CI, unit tests, fake/live separation, safe fallback. No merge based on document claims alone. Final integrated APK produced only from successful main CI.

## Reviewed handoff heads — 2026-12-05

All five heads descend from the actual shared BASE_SHA `3ced939706acd3290df41852f1654d7c6235e115`. M uses `integration/m-review-20261205` for combined verification. Original feature branch heads remain separate; no main merge is implied by this review.

| Session | PR | Original reviewed head | Original latest PR CI |
|---|---|---|---|
| A | #2 (draft) | bbe25ab71ed8df31ec175af7718988529f049482 | 47388689355 success |
| B | #6 | 171d74e81f20776dbf5a17ed795b8f84d56cf261 | 47393926377 success |
| C | #3 (draft) | 8b2cfe9ab7d896d9dd1b914d8b979cb8fa444845 | 47389217487 failure; wrapping defect |
| D | #5 | 0f239ae585f2e4f96f64036031c13e1d249a9d25 | 47391790405 success |
| E | #4 | 5066d95a0faef0fcc9b92630d3f323e46af9584e | 47390454648 success |

Read [the M review](reviews/2026-12-05_M_INTEGRATION_REVIEW.md) before follow-up work. Fix against the exact reviewed head or M's published review head, identify carried fixes, preserve ownership and do not force-push. PR CI validates a synthetic merge SHA; use artifact `build-info.txt`/`integration-evidence.json` for the actually built commit.

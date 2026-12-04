# Parallel session instructions

Repository: Superl3/Aura_HUD (not AuraHUD without underscore). M publishes the exact initial main BASE_SHA externally after checking CI. No branch starts from an invented SHA. Fetch latest main, compare expected baseline, branch from the published commit, no force push. Proposed ownership and branches:

| Session | Branch | Owned paths | Deliverable |
|---|---|---|---|
| A | feature/hud-renderer | hud-renderer/ | XR SceneCore HUD, hidden/show, optical view, mock renderer tests |
| B | feature/hardware | hardware/ | capability probes, head/input/audio/camera, no speculative APIs |
| C | feature/utility | feature-utility/ | dashboard, notification display, memo, teleprompter |
| D | feature/assistant | feature-assistant/ | speech, translation, Conversate, AI |
| E | feature/companion | companion-transport/, phone-companion/ | authenticated pairing/transport, phone permission and data minimization |
| M | main / integration branches | app/, core-contract/, root Gradle, CI, docs/ | integration, permission and version alignment |

M owns shared files including version catalog, app Manifest, app entrypoint, core-contract and shared docs. Library build/manifest changes affecting shared permissions or dependency versions require M request; otherwise module-local source/tests are owned by its session. Sessions must use fake providers and no dependencies on unfinished modules. Own module README/evidence under its directory; request M documentation changes. Do not alter previous projects. No real keys or sensitive payloads. No unapproved firmware/root/system edits.

Each session: read six docs plus BASELINE_RESEARCH, inspect actual remote base, implement, run relevant Gradle testDebugUnitTest and assembleDebug, open PR to main, provide changed files/commit/PR/CI status/device evidence or specific blockers and required integration changes. Tests not run are NOT_TESTED. Required M merge checks: ownership diff, ABI, dependencies, permission/manifest, Gradle/CI, unit tests, fake/live separation, safe fallback. No merge based on document claims alone. Final integrated APK produced only from successful main CI.

# Integration test plan

CI: JDK 17, Gradle 9.6.0, Android SDK 36, run testDebugUnitTest and both assembleDebug. Verify all reports, exact head SHA, merged manifest, no dangerous permission added without review, and artifacts with hashes. Current tests cover hidden reducer, invalid state, fake sensor/service origin and transport disconnect. No instrumented/device test performed at bootstrap.

Device gate (Aura + Compute Puck; record firmware/OS/build SHA; sanitize logs):
1. Install exact Puck debug APK; launch; verify the selected Native unmanaged Full Space path and real optical view (test explicitly selected Managed fallback separately). Hidden content must be absent, no opaque panel or system overlay. Explicit reveal/hide, focus/lifecycle/back/relaunch, app exits normally.
2. Pose reference space, head/pad/hand events, debounce, accidental input; hardware absent/denied must not crash.
3. Mic permission denial/revocation, stop and cancellation; camera list/frame output only with consent, no persistent capture; record capability not assumption.
4. Dashboard/time and localized text, notification consent, memo/teleprompter readability; missing data/fake labels.
5. Speech partial/final, ko/en, translation, conversational flow; no background recording, missing credentials/network fallback.
6. Phone absent, authenticated pairing, disconnection/reconnect, denied notification access, no unauthorized relay or payload logs. Puck remains useful independently.
7. Check UI and logs for explicit MOCK vs live; no raw private data in evidence, no unapproved firmware/system changes.

APK provenance: CI run ID, commit SHA, package io.github.superl3.aurahud (phone suffix .phone), checksum, install command. Device-verified labels require actual observation; failures record exact symptom and status. M integrates only after CI and ownership/contract checks. Do not use physical capture features while driving or when situational awareness is required.

## M combined review gates — 2026-12-05

CI additionally installs the pinned NDK/CMake, runs A native host regression through testDebugUnitTest, records test XML totals, actual merged manifests, APK native library entries/checksums and resolved debug runtime dependencies in `integration-evidence-<built SHA>`. These artifacts are evidence of the compiled default profile only. Root APK source SHA comes from git, not the feature PR head label. Optional ML Kit source is not compiled by the default profile.

Required regressions before live integration:
- C English exact-fit wrapping and separators, preserving existing Korean/emoji/long-token cases.
- A consumes C's page-index Teleprompter data verbatim, including late short pages and footer.
- B cancellation holds capture ownership while asynchronous device cleanup is blocked; no second PCM source or external recognizer can acquire it.
- E disconnect before notification acceptance, offline removal, reconnect: no stale notification replay; delayed receiver across policy change must discard the old generation. Test lost ACK after acceptance separately (existing dedup is expected).
- E NSD service rename/collision and pin verification before sharing the secret.
- A rapid Activity replacement while old XR cleanup is in progress; wait/retry without overlapping sessions.
- B unsupported Native tracking must remain UNAVAILABLE across refresh even without permission.
- One navigation/timer owner: SELECT/BACK once, live interaction resets idle, streaming alone never wakes/extends indefinitely, explicit teleprompter playback follows the chosen limit.

Current review verdict is HOLD: successful default CI does not close the live app composition, native tracking bridge, reconnect, translation backend or new-device gates. Record results in the review PR and sanitized evidence; do not enable media capture or change device settings as part of CI review.

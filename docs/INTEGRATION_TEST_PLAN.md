# Integration test plan

CI: JDK 17, Gradle 9.6.0, Android SDK 37, run testDebugUnitTest and both assembleDebug. Verify all reports, exact head SHA, merged manifest, no dangerous permission added without review, and artifacts with hashes. Current tests cover hidden reducer, invalid state, fake sensor/service origin and transport disconnect. No instrumented/device test performed at bootstrap.

Device gate (Aura + Compute Puck; record firmware/OS/build SHA; sanitize logs):
1. Install exact Puck debug APK; launch; verify actual managed Full Space and real optical view. Hidden content must be absent, no opaque panel or system overlay. Explicit reveal/hide, focus/lifecycle/back/relaunch, app exits normally.
2. Pose reference space, head/pad/hand events, debounce, accidental input; hardware absent/denied must not crash.
3. Mic permission denial/revocation, stop and cancellation; camera list/frame output only with consent, no persistent capture; record capability not assumption.
4. Dashboard/time and localized text, notification consent, memo/teleprompter readability; missing data/fake labels.
5. Speech partial/final, ko/en, translation, conversational flow; no background recording, missing credentials/network fallback.
6. Phone absent, authenticated pairing, disconnection/reconnect, denied notification access, no unauthorized relay or payload logs. Puck remains useful independently.
7. Check UI and logs for explicit MOCK vs live; no raw private data in evidence, no unapproved firmware/system changes.

APK provenance: CI run ID, commit SHA, package io.github.superl3.aurahud (phone suffix .phone), checksum, install command. Device-verified labels require actual observation; failures record exact symptom and status. M integrates only after CI and ownership/contract checks. Do not use physical capture features while driving or when situational awareness is required.

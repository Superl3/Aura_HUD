# R2 — AuraHUD independent technical audit (start here)

This is a frozen **review snapshot**, not a release, not the default branch, and not a claim of device acceptance. Audit this checkout as the sole product source of truth. All intended current implementation is already in this tree; do not assemble it again by merging old PRs. No chat history or local developer disk is required for the source review.

## 1. Scope and identity

- Repository: Superl3/Aura_HUD
- Review branch: review/r2-audit-20261205
- Integrated production-source commit: b57b78d6d05979287eea8c2c2a1cf7ddbabebf8d
- Integrated tree before audit material: acaf619d063affac95ded12fd00cac50867745ee
- Inputs: M3 with all six P/I/E3/U/X/V2 heads, N10 47a2c1e263282188f7b5fb31932700cfc8e87d6f, Product UI b46ac0afd0df298b0f5361088482f92d3ef3e2f9.
- Snapshot provenance: [R2-SNAPSHOT.json](docs/audit/R2-SNAPSHOT.json).
- Audit-material commits after the production-source commit contain review documentation, evidence and host-only replay tools. They are not a new device-tested product.
- N may continue separately. Do not follow its moving branch, and do not pull main to update this snapshot. If a later snapshot is explicitly supplied, audit the delta separately.

## 2. Product requirements (current, supersede bootstrap descriptions)

AuraHUD is a personal visual and voice AI interface for XREAL Aura + Compute Puck, not just a dashboard and not a firmware mod. The user prioritizes:
1. Record actual outward RGB camera output independently of XR compositor/screenshot crop, preserving the camera's useful available FOV. Do not equate it with the entire human visual field. Local MP4 video, optionally microphone audio, independent of HUD visibility.
2. ChatGPT/OpenAI preferred: understand fresh selected real camera frames, receive Korean/English voice, respond audibly through Aura speakers and present captions. Local command and legacy Gemini/speech remain alternative providers. AI may interact with existing utilities through constrained tool calls and explicit approval, not arbitrary device control.
3. One shared camera owner and one microphone arbitration path; recording and AI may share the producer. Local capture and external upload approvals independent. Explicit stop, correct cleanup, bounded memory/backpressure, timestamps, generation-scoped ownership, observable active status.
4. Native OpenXR single session, transparent head-relative glanceable HUD with larger functional menu. Managed is explicit alternative only. Retain head-up invocation; prefer intentional palm/wrist postures, either-hand interaction without fixed left/right roles, reject ordinary incidental pinch, and validate actual capability rather than assume eye gaze or whole-arm tracking. Left/right wrist shortcut hypotheses need physical validation. Natural-trial profile is not the default.
5. One coherent Puck/phone pairing and connection experience, reuse verified prior wireless bridge approach. Wi-Fi Direct, saved authenticated pairing, optional user-approved Internet sharing through VPN without repeated manual proxy setup, app-specific communication independent of VPN, no silent network/permission bypass. Phone relay, notifications and recording transfer must honor current generation and separate payload consent.
6. Preserve local utility functions (time, battery, memo, teleprompter, notifications, speech, translation), honest real media/AI/network indicators, product UI separate from developer diagnostics. V2 public Android APIs only; E4 Accessibility-dependent actions and approved digital screen capture remain gated until genuinely supported and approved.

Platform: Puck Android 14/API34, phone companion min API28, compile/target36. No root, firmware change, privileged/private API speculation, silent permission escalation or private scene/data upload. Device test approvals apply only to the explicitly approved test scope, not to an independent audit agent.

## 3. Read order — one checkout, not many PRs

1. This file and [current evidence/acceptance matrix](docs/audit/R2-STATUS.md).
2. [M3 composition handoff](docs/integration/M3-FINAL.md) and [N connectivity handoff](docs/integration/N-HANDOFF.md). These explain ownership and historical observations, not guaranteed truth. Read the last N9/N10 entries.
3. Inspect actual source entrypoints in the table below, then their tests. Read a module handoff only when it helps answer a specific finding. Earlier M0/M1/M2 docs and review files are history; do not use them as current design specs.
4. [S7 evidence index](evidence/stock-device/s7/README.md), then [reproduction instructions](docs/audit/R2-REPRODUCE.md).
5. Write an independent review report using the finding format below.

| Boundary | Start in this tree | Supporting historical document |
|---|---|---|
| App composition/lifecycle/ownership | app/src/main/kotlin/io/github/superl3/aurahud/{HudActivity,LiveComposition,ProcessMedia,MediaCaptureService,M3RealtimeSession,PuckRealtimePorts,ControlsActivity,M3ControlsPanel,ProductSections}.kt; app manifest/Gradle | docs/integration/M3-FINAL.md |
| Shared authorization and session contracts | core-contract/src/main | docs/integration/M0-HANDOFF.md (historical) |
| Camera/PCM/encoder/player | hardware/src/main; SharedMediaEngine.kt, PcmAudio.kt, actual implementation | hardware/P-HANDOFF.md; evidence/stock-device/CAMERA_AUDIO_MATRIX.md |
| AI protocol/provider/relay | feature-assistant/src/main; feature-assistant/gateway/gateway.py | feature-assistant/I-HANDOFF.md |
| Companion and Internet | companion-transport/, phone-companion/, wireless-bridge/, NConnectionActivity.kt | companion-transport/E3-HANDOFF.md; docs/integration/N-HANDOFF.md |
| Native and natural interaction | hud-renderer/src/main/cpp, JNI/ingress/presentation, hardware NaturalGesture/WristGesture | hud-renderer/X-HANDOFF.md; hardware/U-HANDOFF.md; stock XR/S6 evidence |
| Utility state and system control | feature-utility/, system-control/ | feature-utility/C2-HANDOFF.md; system-control/V2-HANDOFF.md; stock-device/v/V2-STOCK-CONTROL.md |
| Builds and evidence | .github/workflows/android-ci.yml, tools/ci/collect_integration_evidence.py, wireless-bridge/native/build.sh | docs/audit/R2-REPRODUCE.md |

## 4. Independent review questions (prioritize severity, not breadth)

P0 — Prove or disprove resource and consent correctness: race between start/stop/FGS promotion and teardown, replacement and stale grants, mic arbiter and speaker focus, Camera2 output/PTS/buffers, orphan partial files, cancellation/reconnect, external epoch revocation at actual send boundary, tool authorization and replay, fail-closed behavior and logs/secrets. Trace actual Android composition, not just Fake interfaces. Verify model/gateway protocol and error handling; do not infer real API success from loopback.

P0 — Verify Native OpenXR session ownership and device-capability truthfulness; no hidden-layer or tracking-lifecycle leaks. Verify N group/network/route/VPN ownership, stale callbacks, exact SSID recovery, TLS pins/authentication, egress and DNS, stop/revoke, no accidental fallback or bypass, and compatibility of E3 app-specific relay with N VPN. Inspect platform constraints on API34 and target36.

P1 — Trace actual UI transitions and labels, private data handling, controls vs native HUD, gesture ownership/dwell, local-vs-remote actions, legacy provider/Utility integration; identify dead or unreachable paths and misleading success states. Audit build/CI/reproducibility including pinned HEV native source and signing separation. Review measured overhead only where evidence supports it.

Separate definite reproducible defects, plausible risks, missing device evidence and optional improvements. Avoid rewriting the whole project or padding a review with style preferences. Do not give broad PASS on the basis of test count. Prioritize issues preventing real recording, AI or stable connected use.

## 5. Deliverable and boundaries

Produce one report (suggested path docs/reviews/R2-INDEPENDENT-AUDIT.md in your own output branch or standalone report, not this frozen branch):
- Reviewed exact commit/tree, actual commands and test results, limitations.
- Executive disposition: blocking defects / ready for S7 with conditions / insufficient evidence.
- Findings R2-001 etc with severity, exact file + line/function, source trace or reproducer, impact, recommended minimal fix, regression test, owner (M3/P/I/N/U/X/V2/S7), and confidence. If unresolved, say what observation would distinguish hypotheses.
- Release/S7 gate checklist and a prioritized remediation plan. Distinguish current code defects from old fixed findings.
- Keep real OpenAI/Gemini requests, hardware changes, recording, pairing, permissions, APK replacement, VPN changes and external uploads out of this review. Use synthetic fixtures and host tests only unless separately authorized. Never access stored credentials/private recordings. If a device test is necessary, specify it for S7; do not perform it.
- No direct main merge, no closing or modifying old PRs, no moving this review branch, no broad fix implementation unless explicitly requested. You may inspect a historical commit only for a particular proven issue. The single checkout is sufficient for the initial audit.

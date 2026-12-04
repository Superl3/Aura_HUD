# M integration review — 2026-12-05 (Asia/Seoul)

## Verdict

**HOLD — not ready to merge into main as a working AuraHUD application.** All five feature branches share the correct S baseline and combine without file conflicts. Four original PR CIs pass; C's original CI fails. This M review carries three verified corrections, but E reconnect defects and M composition work remain. A successful default combined CI build must not be reported as completed live functionality or device validation.

Review branch: `integration/m-review-20261205`. Main baseline: `3ced939706acd3290df41852f1654d7c6235e115`. This review does not change any original feature branch or merge main. Obtain the actually built review SHA/run ID from the review PR and CI `integration-evidence.json`; a pull-request build uses its synthetic merge SHA.

## Exact input revisions and ownership

| Session | PR | Reviewed head SHA | Changed files | Owned roots | Original latest PR CI |
|---|---|---|---:|---|---|
| A | [#2](https://github.com/Superl3/Aura_HUD/pull/2), Draft | `bbe25ab71ed8df31ec175af7718988529f049482` | 16 | hud-renderer | [47388689355](https://github.com/Superl3/Aura_HUD/actions/runs/47388689355), success |
| B | [#6](https://github.com/Superl3/Aura_HUD/pull/6) | `171d74e81f20776dbf5a17ed795b8f84d56cf261` | 9 | hardware | [47393926377](https://github.com/Superl3/Aura_HUD/actions/runs/47393926377), success |
| C | [#3](https://github.com/Superl3/Aura_HUD/pull/3), Draft | `8b2cfe9ab7d896d9dd1b914d8b979cb8fa444845` | 6 | feature-utility | [47389217487](https://github.com/Superl3/Aura_HUD/actions/runs/47389217487), failure |
| D | [#5](https://github.com/Superl3/Aura_HUD/pull/5) | `0f239ae585f2e4f96f64036031c13e1d249a9d25` | 13 | feature-assistant | [47391790405](https://github.com/Superl3/Aura_HUD/actions/runs/47391790405), success |
| E | [#4](https://github.com/Superl3/Aura_HUD/pull/4) | `5066d95a0faef0fcc9b92630d3f323e46af9584e` | 17 | companion-transport, phone-companion | [47390454648](https://github.com/Superl3/Aura_HUD/actions/runs/47390454648), success |

All five merge bases equal the baseline above. Original changes total 61 files; no original module-ownership violations, shared core/app/catalog edits or textual merge conflicts. E changes its own phone Manifest and intentionally compiles canonical transport/wire source into the separate phone application. No feature-to-feature dependency was introduced. All shared documents and required seven stock-device evidence files were read.

## Confirmed findings and corrections

### F1 — P1: C's exact-fit English wrapping is broken — FIXED in M branch

`feature-utility/.../UtilityText.kt` counted trailing separators returned by line BreakIterator before deciding whether the next word fits. `pages("one two three", Locale.US, 7, 2)` produced multiple pages instead of `one two\nthree`. Original CI test `wrappingKoreanEnglishAndLongToken` fails at line 208 because `.single()` receives multiple pages.

The original source and tests reproduced **13 tests / 1 failure** in an independent JVM harness. The fix excludes trailing separators from word-fit decisions and prevents separator-only overflow from making a new line. Existing expectations were preserved. One new test covers exact-fit trailing whitespace, consecutive tokens and preserved in-line spacing. Fixed C harness: **14/14 pass**. Android BatteryManager/AtomicFile were not exercised by this pure harness; combined Android CI is the compile gate.

### F2 — P1: A/C disagree on teleprompter position — FIXED in M branch

C `UtilityController.kt:478–483` sends an already paginated display string plus footer and `position=scriptPage` (zero-based page index). Original A `HudPresentation.kt:83–89` interprets that integer as a UTF-16 offset and substrings the page. Thus page 1 loses a leading character and a later short page can become empty.

M fixes the shared semantic contract to a page index, without changing constructor signatures, and A now renders text verbatim. The renderer regression covers Korean, emoji, page 0, page 1 and page 42 with a short final page. Shared contract/docs and A handoff text are aligned.

### F3 — P1: B capture ownership can be released during device teardown — FIXED in M branch

Original `hardware/.../CaptureGate.kt:50–54` performs cancellable joins in an already cancelled channelFlow body, then clears `busy`. The upstream producer can still be releasing AudioRecord or camera resources. A new PCM collector or D external recognizer can acquire the gate before cleanup completes.

A deterministic test blocks source cleanup in NonCancellable, cancels downstream, then tries a second collection. Original B's existing 11 tests pass, but the new regression fails against the original implementation. The corrected gate waits for producer and monitor teardown in NonCancellable before releasing ownership, and uses a finally around the idle callback. Fixed B harness: **12/12 pass**. This preserves exclusion; it does not promise recovery from a permanently blocked vendor call.

### F4 — P1: E replays a removed notification after disconnect — OPEN, E

Locations: `phone-companion/.../RelayListener.kt:77–79`, `PhoneLink.kt:67–80,103–105`, `companion-transport/.../wire/Wire.kt:159–188,200–206`.

Reproduction: notification N is queued; the network drops before the receiver accepts its complete frame; N remains pending. The user removes N while disconnected. RelayListener removes its ID, but PhoneLink rejects the dismiss enqueue while disconnected. On reconnect the mailbox resends N. Active-notification sync no longer has its old ID and cannot issue its tombstone, so removed content reappears.

**Executed reproduction:** actual production Mailbox/WireSession, authentication/framing and real loopback sockets, with first delivery truncated after the frame type byte. Two diagnostic tests: stale replay assertion **FAIL**, counterfactual discard-old-snapshot control **PASS**. The Android callback/send precondition was verified in source, not run on Android. Lost ACK *after acceptance* is a different case and is correctly suppressed by existing dedup. This does not demonstrate a TLS bypass.

Fix: rebuild an authoritative current notification snapshot before reconnect delivery, or persist ordered tombstones. Explicit memo/script delivery retries must be handled separately. Add a permanent Android/controller-level regression plus wire test. This defect prevents E approval.

### F5 — P1: E receiver buffers are not scoped to authenticated connections — OPEN, E/M

Locations: `PuckCompanionTransport.kt:40–43,154–163,189–193,213–221`; C `UtilityController.kt:246–269`.

The two buffered Channels live as long as the transport. Automatic socket disconnect only changes state to CONNECTING; only explicit stopLocked drains the channels. A paused/slow collector can receive old queued notification bodies after policy change and reconnect. C sees CONNECTED and accepts them as current, with no generation field to reject them. Clearing C's visible snapshot alone is insufficient. This finding is source-traced; no Android scheduler execution is claimed.

Fix: invalidate old unconsumed data on every authenticated connection end; make delivery carry/verify a connection generation, including observer restart and policy-change cases. A drain-only fix should not leave an already-dequeued old item publishable. Revoke, pairing change and consent removal need the same lifetime rule. Regression: buffer old data, pause consumer, disconnect/policy-change/reconnect, resume consumer, assert no old data is delivered.

### F6 — P1 integration: A and C both own navigation and idle deadlines — OPEN, M/A/C

A HudHost `render/onInput` has its own selected index and 12/20/60-second deadlines; C has circular first-item selection and 15-second idle / 90-second explicit playback. Sending input only to C does not refresh A's deadline when the mode remains unchanged. Sending input to both double-processes SELECT/BACK and menu selection. Active teleprompter use may be hidden by an unrelated A timer.

Decision: C/M own feature navigation, input dispatch and idle policy; A needs an explicit presentation-only path. A may still fail closed on lifecycle/renderer failure. One event must be handled once; state streams from C must not overwrite D while D owns the HUD. Implementation and a cross-module input/time regression remain required.

### F7 — P2: A treats temporary XR ownership during Activity replacement as terminal — OPEN, A/M

`NativeHudRenderer.kt:45–49` clears wanted and fails if the old Activity's native worker still holds the lease. The old worker releases asynchronously at `64–66`. The new instance does not listen for release or retry; HudHost calls start only on onResume. A rapidly recreated/resumed Activity can remain blank even after cleanup finishes. This is a source-traced lifecycle ordering defect; not reproduced on Puck.

Fix: bounded foreground-only retry or ownership-release notification, cancelled on stop/destroy and never creating a second session. Test old owner cleanup overlapping a new Activity, plus terminal runtime failure.

### F8 — P2: B reports permission-required for a known unsupported native feature — OPEN, B

`LiveHardware.attachNative(false,false)` sets UNAVAILABLE, but `refresh()` unconditionally changes missing head/hand permission to PERMISSION_REQUIRED (`153–154,207–215`). Permission cannot enable an unsupported native feature; after grant, unsupported/no-sample state can also retain the wrong value.

Fix capability precedence: closed/inactive, support, permission, current tracking validity, failure. Preserve known unsupported native tracking as UNAVAILABLE. Add tests for unsupported + missing permission, grant, refresh, restart and supported-but-denied cases.

### F9 — P2: E ignores the actual registered NSD name — OPEN, E

`PuckCompanionTransport.kt:118` ignores returned serviceName. `PhoneLink.kt:42–49` derives the expected name from the certificate and `AndroidLan.kt:155–156` filters by exact equality. Android may rename an NSD service on collision. A renamed valid Puck cannot be discovered with the current logic.

Fix discovery as an untrusted hint and keep certificate pinning as identity, including reconnect after name change. Never transmit the secret before pin verification. Test registration name different from requested name. [Official NSD guidance](https://developer.android.com/develop/connectivity/wifi/use-nsd) requires retaining the actual registered name.

## M composition and delivery gaps (not mislabeled as feature-branch ownership violations)

### M1 — Puck entry point and permissions are still bootstrap

`app/MainActivity.kt:16–20` creates the two-argument MOCK HudHost and a reducer. SelectFeature has no composed implementation; B/C/D/E providers are not instantiated. The Manifest remains FULL_SPACE_MANAGED. The combined APK therefore contains modules but launches the mock harness.

M must provide the Native unmanaged activity configuration, explicit Managed fallback activity, lifecycle-safe selection, a working deliberate input path, feature routing, runtime permission/consent UI, text editor/import approval and failure/unsupported UI. Existing fakes remain explicitly MOCK. No automatic mic/camera/model/cloud operation should start at launch. Phone app has real relay UI, but no Puck pairing UI exists yet.

### M2 — Native same-session pose/hand bridge is still a placeholder

A `native_hud.cpp:261–262` has a comment for the B frame hook. It does not yet enable hand tracking extensions, create LOCAL head reference or feed JNI samples into B. B's nativeHead/nativeHand are consumers only. Do not create Jetpack Session simultaneously as a workaround. Negotiate extensions, support, permissions, reference space, tracked/valid flags and XR-to-Android time mapping in A's existing owner. Managed fallback must propagate capability/tracking loss into updateHeadPose(null), since B's pose stream emits only valid poses.

B's physical touchpad mapping and optional gestures are intentionally disabled until attributed/tested. A real input fallback and unmanaged input verification are required before enabling the daily-use HUD.

### M3 — B/D microphone exclusion and D controls need wiring

B owns its capture gate and external-recognizer lease; D has a MicrophoneGate. M must provide one effective shared acquisition path without raw-source bypass or double-locking, with cancellation and resource cleanup completed before restart. D currently accepts RecognizerOwnedAudio; supplying B AudioSource directly returns PCM_UNSUPPORTED. External PCM support on the Puck remains unverified.

Add runtime RECORD_AUDIO, RecognitionService visibility and network declarations only with actual user-triggered features. Supply language/model controls, typed fallback, per-request text preview/approval and transient key/model controls. Clear controller/settings on hide, pause and feature exit. No isolated D defect of comparable severity was found in this review, but Android callback/HTTP/device behavior is not proved by its fake-driven tests.

### M4 — Translation is not delivered in the default build

The default translation source returns TRANSLATION_NOT_APPROVED. ML Kit code and dependency are excluded unless a separate opt-in property is enabled; that optional profile is not verified by default CI. It must stay described as unavailable until a permitted backend is selected, compiled and tested. Conversate is bounded manual utterances and its local summary is an excerpt, not AI inference. These are delivery limitations, not reason to auto-enable external services or remove consent.

## Build, dependency and permission review

- Android compile/target 36, Puck min 34, phone/shared min 28 and XR 1.0.0 retained.
- Existing NDK 27.0.12077973, CMake 3.22.1, OpenXR loader 1.1.65 and optional ML Kit 17.0.3 pins moved into M's version catalog without upgrading them. NDK/CMake provisioning is explicit in CI.
- CI resolves both debugRuntimeClasspath reports and exports merged manifests, test XML totals, APK hashes and native library entries. Inspect the actual run artifact for dependency selections; declared pins alone do not prove the resolution.
- Original A–D did not add Puck permissions. E's notification listener uses BIND_NOTIFICATION_LISTENER_SERVICE; relay service is non-exported and declares connectedDevice FGS with its required permission.
- [Android FGS guidance](https://developer.android.com/about/versions/14/changes/fgs-types-required) permits CHANGE_WIFI_MULTICAST_STATE as a connectedDevice prerequisite. It should not be removed as an arbitrary unused permission.
- [Local network guidance](https://developer.android.com/privacy-and-security/local-network-permission) keeps target <=36 under INTERNET; no target-37 local-network permission migration is applied here.
- No root, firmware/device-setting changes, personal data collection, hardware install, old-project modifications or API key commits were performed by this review.

## Executed verification and scope

Initial combined push CI [47398124733](https://github.com/Superl3/Aura_HUD/actions/runs/47398124733) stopped before tests because Maven Central returned HTTP 429 for the pinned OpenXR loader POM. This is an observed dependency-download failure, not a compiler/test result; versions were not changed to bypass it. Use the later exact-head run for build acceptance.

| Check | Result and scope |
|---|---|
| Git ancestry/owned roots/local merges | PASS, all exact heads above |
| Original C JVM suite | 13 tests, 1 reproduced failure |
| Fixed C JVM suite | 14/14 pass, real core/controller/text; Android source implementations excluded |
| Original B suite | 11/11 pass |
| Original B + new cancellation regression | 12 tests, 1 reproduced failure |
| Fixed B suite | 12/12 pass |
| A native mailbox/frame-policy host executable | PASS with g++ C++17 -Wall -Wextra -Werror; no OpenXR driver execution |
| E replay diagnostic | 2 tests, 1 known failing regression + 1 control pass; real wire/loopback, Android callbacks not run |
| Full default combined Android build/tests | See exact review CI SHA/run and integration-evidence artifact; must pass before any build claim |
| Optional ML Kit build | NOT_TESTED, excluded |
| New combined app on Aura/Puck/phone | NOT_TESTED |

The failing E diagnostic is intentionally preserved under tools/review as a **review reproduction**, not silently counted as a passing standard test. Default CI success does not close F4. Source: tools/review/StaleNotificationReplayRegression.kt. Sanitized observed log: [E replay reproduction](2026-12-05_E_REPLAY_REPRODUCTION.txt). It contains synthetic data only.

To reproduce with JDK17+ and a directory of Maven Central jars (Kotlin compiler-embeddable/stdlib/script-runtime/daemon 2.2.10, its kotlin-reflect 1.6.10 dependency, coroutines-core-jvm 1.10.2, JUnit4.13.2, Hamcrest1.3, JetBrains annotations23.0.0): set AURAHUD_REVIEW_JARS and run `bash tools/review/run-companion-replay-regression.sh`. Exit 1 is the currently observed failing behavior. This is not a production device test.

## Acceptance and next ownership

1. E fixes F4/F5 with connection-generation/snapshot tests and F9 discovery rename handling; original successful CI is insufficient.
2. A/M fix F7 and presentation-only behavior for F6; B fixes F8. Keep the three M corrections when rebasing; do not reintroduce them from older branches.
3. M supplies composition/Manifest, one input/time owner, B/D mic policy, pairing/import/consent controls. A/B supply one native pose/hand bridge or explicitly scope those capabilities unavailable.
4. D/M resolve the missing translation backend separately; prove a permitted optional profile before claiming translation.
5. Run combined Gradle, native host and integration regressions, inspect exact merged manifests/dependency selections, then test the exact APK on stock hardware. S observations apply only to the earlier diagnostics.
6. Record hidden-at-launch, reveal/hide/timer, rapid replacement/relaunch, permission denial/revoke, no-device fallback, transport disconnect/policy change, speech/camera concurrency and long-run optical behavior. Only after the stated merge gates pass should M merge and publish a main-built integration APK.

Build review artifacts are debug/test artifacts, not a release or a claim that all features work. Packages remain `io.github.superl3.aurahud` and `io.github.superl3.aurahud.phone`.

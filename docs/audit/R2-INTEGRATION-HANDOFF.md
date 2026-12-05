# R2 integration handoff — HOLD pending R3 / S7 gates

Date: 2026-12-05 KST. Scope: one isolated integration checkout; no modifications to lane worktrees, R2 frozen branch, main, or real devices.
Common intake: 9b661c1af4724b587b8216f6630a48459bfb2f81. Merge before boundary fixes: 47d32838427e3885d6215201e7ebc5f0e454a75c.
Exact integrated code+evidence commit is the branch/PR head and CI headSha, not the earlier merge. All five lane heads merged with no textual conflicts; no old PRs need to be individually merged.

| Lane | Exact merged head | Handoff |
|---|---|---|
| RM | 44154fcfe80f5e5abd3bd73658888422d340816b | [RM](R2-RM-HANDOFF.md) |
| RP | a4b7f6b5e6bf40ecdcffbc4658ce3970c24d2aa2 | [RP](../../hardware/RP-R2-HANDOFF.md) |
| RI | f90f27c1b9385b4c53603bb9736c6c60890cfcd2 | [RI](../../feature-assistant/RI-R2-HANDOFF.md) |
| RX | 9edc667f989652d5132e5d733f0b1914e92e270f | [RX](../../hud-renderer/RX-FINAL.md) |
| N | 73824d1a9060d28af0ebb75d9ca76ddd8173b556 | [N](../integration/N-R2-HANDOFF.md) |

## Cross-lane changes

- ProcessMedia.recoverIdle invoked once on idle HUD creation. Actual RP recoverAbandonedPartials off main, engine CameraOwnership, no new capture while recovery is running. Explicit counts in diagnostics; private .recovered not exported. RP still performs bounded pre-recording recovery. Real app boundary Robolectric regression verifies stale incomplete orphan removed, recent and existing MP4 unchanged, no capture or export publication.
- RI publishes THINKING before starting queued tools after audio drain, RM reads authoritative controller phase rather than delayed presentation mirror; existing F2 fresh press/600ms/lease/current request/speaker release checks unchanged. Regression asserts THINKING and no pending playback at dispatcher entry. No Enter approval, no permission expansion.
- UI explains local A/V vs AI-ready, 30min/3GiB accepted sample payload limit and no rollover. Diagnostics separate original capture/finalization issue, size cap, PCM gaps/stale/encoder overruns/clock discontinuities, orphan counts and prior finalized result. Error-salvaged MP4 remains distinct from success; no automatic recovered-file export.
- N retains AUH4 upgrade; both Puck and Phone versionCode 15 and 0.5.0-r2-review names, natural-trial explicit suffix. Same package IDs; no signing change or install.
- RM strict checksum verification was failing on Linux for four unlisted metadata files. Retrieved exact bytes from canonical HTTPS Maven Central and matched published SHA1 sidecars, added SHA256 pins for bc-jdk18on-bom-1.80.2.module, guava-parent-33.4.0-jre.pom, junit-bom-5.10.2.module and junit-bom-5.11.0-M2.module. Not independent publisher-signature attestation. No disabling verification, lock or trust relaxation. Further Linux dependency gaps remain possible.
- Integrated CI uses N's eight-round exact suite/XML verification and preserves reports, using wrapper when present. Repetitions run before the full suite because the filtered bridge executions replace that module's XML; force a final unfiltered bridge test execution so integration evidence contains the complete suite. No retry-until-pass. Shell script LF checkout rule; old standalone tools/review replay helper is historical, not the integrated acceptance harness.

## Observed host tests

Executed Windows Gradle 9.6.0/JDK17/SDK36 with sanitized process PATH, strict locks/checksums, --offline --no-daemon --max-workers=2 --continue testDebugUnitTest :app:compileDebugKotlin :phone-companion:assembleDebug. All product code and app unit tests compiled; Phone APK assembly succeeded; full command exit 1 due to one Windows bridge failure. Exact XML results: app 48, companion-transport 37, core-contract 18, feature-assistant 42, feature-utility 31, hardware 78, hud-renderer 38, phone-companion 1, system-control 21, wireless-bridge 42. **355/356; 1 failure, zero errors/skips.** SocksUdpTest.udpRoundTripAndControlClose: java.net.SocketTimeoutException Read timed out. Do not attribute this definitively to the host or waive it. Earlier N exact Linux repetitions passed independently; integrated Linux repetitions still required.

- Gateway + S7 replay: 12/12 PASS, synthetic loopback only.
- HEV provenance tests: 5/5 PASS.
- Native: extracted pinned XR AAR and NDK27 JNI headers through Gradle strict dependency verification, WSL C++17 host tests with actual TrackingSampler fault injection and mailbox/lifecycle/color: Debug/Release all four PASS. Initial Windows/WSL script path/CRLF invocation failed; corrected LF and explicit header path; no production changes for those failures beyond LF checkout policy.
- Windows Puck package not attempted because clean HEV provenance requires Linux NDK29. No reusing stale HEV binaries. Phone local debug hash is in host evidence; not S7 signer or candidate.
- Integrated remote CI must be observed at exact head. Prior exact R2 snapshot CI passed; RM lane CI failed on missing checksums. N lane 73824d1 push 47529057418 / PR 47529063133 / loopback 47529057481 SUCCESS. RI, RP, RX earlier code push green; exact head PR status must be checked, not presumed. No integrated green claim before observed result.

## All findings — integrated code disposition (not independent closure)

Each source correction remains subject to R3 and device gates. Risk mitigation is not proof of absence. Original report and lane handoffs contain detailed tests/reproducers.

| R2 | Owner | Integrated disposition | Remaining |
|---|---|---|---|
| 001 | RM | Source corrected, API34 Robolectric | Actual Puck promotion, notification disabled, early stop and permission timing |
| 002 | RI | Source corrected; 20s burst and real adapter tests | Actual provider long response / AudioTrack drain and measured interruption |
| 003 | RP+RI | Producer/consumer integrated, bounded queues and gaps diagnostics | 30min combined workload; actual drops and freshness |
| 004 | RP+RM | Bounded prefix salvage; exact completion reporting; diagnostic APK not run | Actual Camera2/AudioRecord/codec fault and decoded MP4 |
| 005 | RM+RI | Separate F2 approval/Enter cancel, authoritative quiet phase before dispatch | R3 privacy review; physical F2 reachability and real tools |
| 006 | RP | Slew, acquisition time and overrun simulation | Actual HAL drift/backlog and A/V alignment |
| 007 | RI | Bounded byte/item and separate control lane, 300-event tests | Provider scheduling and slow-link acceptance |
| 008 | RX | Optional failures isolated; actual native fault injection | Physical capability loss and fatal XR errors |
| 009 | RX | Same-session lifecycle reentry and fresh epoch; native tests | Sleep/reconnect |
| 010 | N | Reserved health capacity, timeout/retry; real socket tests | Linux 8-round integrated run and sustained VPN |
| 011 | RP+RM | Mitigated: 30min/3GiB sample cap and explicit UI; no rollover | Decode cap boundary; no >4GiB claim |
| 012 | RI/G | Model invalidity hypothesis rejected per RI official docs; error classification fixed | Authorized actual project/model/modality/price |
| 013 | RP+RM | Safe idle startup recovery connected and regression passed | Actual aged orphan/recovery, no implicit export |
| 014 | RP+RM | Explicit local A/V or AI-ready; fixed tracks, separate upload approval | Physical source/routing |
| 015 | RI | SUMMARY accounting independent of response count | Live 2-minute conversation |
| 016 | RI | Per-turn recoverable errors classified | Actual provider error permutations |
| 017 | N | Ordered high-water IDs, expiry, AUH4 tests | Paired compatibility, sustained operations/replay |
| 018 | RM+RP | Exact finalized file + error prefix state; AI-only no saved claim | Actual device status and file decode |
| 019 | RX | Visible uploaded revision and hide fencing | Wearer flicker and hidden layers |
| 020 | RM+RX | Zero-layer hidden retained; local FGS indicator, AI hidden ends | User-visible actual notification, mic/status |
| 021 | RI/G | Separate issue/consume limits and null usage classification | Actual operator project quotas |
| 022 | RI | Optional image degradation, bounded required TX | Real congestion and revoke |
| 023 | RI | Cancel/truncate and unexecuted calls fenced | Actual GA acceptance and audio head |
| 024 | RI | Gemini thinking/error mapping and fixed endpoint tests | Approved real account/model |
| 025 | N | Dead branch removed, exact SSID/location state | Android/OEM behavior |
| 026 | N | Bounded TLS preauth pool and real TLS regression | LAN churn, slow sources |
| 027 | N | Late group callbacks fenced, N11 preserved | Physical cleanup and short/long outage |
| 028 | RP | Camera callbacks moved off main, bounded worker | Actual Camera2 stall |
| 029 | RP | Approved-source fallback and correct error | Android source and permission races |
| 030 | RX | sRGB/async latest raster mitigated | Optical gray ramp and actual performance |
| 031 | RM | Wrapper/locks/strict verification, HEV gate, four Maven metadata pins, review profile v15 | Clean Linux APK and stable operator-provisioned signer; action tag pin follow-up |
| 032 | All | Actual-path regressions expanded, gateway 12, native 4, HEV 5, Linux repeat gate | Integrated full green CI + R3; Windows UDP failure open; old standalone replay helper remains historical Windows portability limitation |

## Release hold

Mandatory: exact integrated Linux full build, Native tests including actual tracking fault injection, full test XML, eight bridge repetitions, HEV ABI/license/provenance and packaged manifest evidence. Resolve any failure, retain failure evidence. Provision compatible stable S7 Puck/Phone signer through operator-controlled secrets with independently verified cert fingerprint (no secret in Git); ephemeral CI APKs explicitly NOT S7. Independent R3 targeted audit must confirm fixes and N delta, then S7 short physical tests, 5min then up to 30min combined workload with explicit approved real gateway. No 80min capture under current cap; no full-duplex, E4 or digital screen acceptance claim. No main merge, no automatic installation.

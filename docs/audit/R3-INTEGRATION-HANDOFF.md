# R3 integration handoff — HOLD until exact CI, targeted review and S7 gates

Repository Superl3/Aura_HUD. Branch integration/r3-integrated-review.
Production code SHA 5e5187ba8d2031e26c054e39e7e1c7a5f7af2274
Merge before app boundary fixes: 7e816ab6a983f8e172128523ab445d1ee9c7740c.
Intake 0678cd3451cc640baf9a85e35a89f8745c8b534c. Audited R2 integrated f626eaaa3a56592b9221f1d5ba019ce3ad7a6eec.
Original [R3 report](../reviews/R3-INDEPENDENT-REVIEW.md) preserved exactly (79,386 bytes; SHA256 a747c472fd430ae2f5dbd70712a9b2d9651be673bb290d4350093478b8a18aa9).
Use only this integrated tree, not individual PRs. Later documentation-only head may differ from the production SHA; verify diff is documentation only. Do not merge historical module PRs.

## Integrated sources

| Lane | Exact head | Handoff |
|---|---|---|
| RN #32 | 08b099990d0c8b4398d7e37bdbad9e837b6924c6 | [Results](../integration/RN-R3-RESULTS.md) |
| RP3 #31 | 91953cb7ba6fe56f24e895b71c654343e77d58b0 | [Media](../../hardware/RP3-R3-HANDOFF.md) |
| RI3 #33 | a4ef2b183dfa2f0a0a9ec3303f3aeeff63f14620 | [Realtime](../../feature-assistant/RI3-R3-HANDOFF.md) |
| RX3 #30 | 5771218d3208779c46344b2181a749b932bc7fdd | [XR](../../hud-renderer/RX3-FINAL.md) |

All four merged once without textual conflicts. RP3 and RI3 both changed PcmAudio.kt, Git merged disjoint mic shutdown and playback drain changes; integrated hardware/AI/app tests passed. No developer worktrees changed. No device/provider operations.

## RM composition and build boundary

- Connect RX3 NativeRenderBinding -> NativeHudHost with one HudApprovalPreview per ticket, and query exact HudApprovalReceipt. Before arming await fresh actual submitted fully laid-out focused preview, then existing 600ms deliberate F2 gate. While armed, loss/change/context expiry invalidates ticket permanently; no blind rearm. Check current receipt, owner, call, grant, quiet actual speaker and absolute 7s deadline at F2 and before operation. Keep ticket alive through matching memo/notification/utility action and memo mutex authorization predicate; cancel on Enter, owner/visibility/revoke. Managed cannot prove native receipt, therefore sensitive tools denied. Existing actual-send epoch checks remain RI. Receipt is not proof user saw/read optical text. Unit tests exercise actual gate and input, renderer C++ tests actual injected frame boundary; real optical/F2 acceptance remains mandatory.
- Connect RP3 stop(reason) before ledger.stop; distinguish runtime permission, notification/service policy, external revocation, explicit user stop. Service continues STOPPING updates until completion while allowed. No claim of release from finalized file. HUD shows saved prefix/error distinctly; controls expose original capture/finalization issue, clock reanchors/recovery and late mic close metadata.
- Idle recovery no automatic delete: retained/recovered artifacts private, not exportable; counts are per scan, time/scan/failure flags visible; explicit retry while idle, allow later retry for incomplete scans. RP3 holds camera ownership until extractor worker actually returns. Existing completed-file exact path gate unchanged. No deletion policy added. User must manage retained storage through an approved future policy.
- R3-25 explicit denial when audio release cannot be confirmed; no bypass.
- Authenticated logs on reviewed f626eaa showed two missing Maven verification POMs; intake fixed them. Latest intake/RX3/RP3 CI failure: guava-parent-33.4.8-jre.pom missing; pinned from canonical Maven Central HTTPS bytes with SHA1 sidecar match, SHA256 a03c5199a1be14443df7fd40ba8673b1c6aae04deef6688ce7d573ea489e3a20. RI3 CI also encountered Maven Central 429 for bc-jdk18on-bom POM (already pinned). No verification or locking disabled. Canonical repository sidecar consistency is not independent publisher attestation. Additional uncached dependency metadata or throttling may fail CI; inspect exact logs.

## Host verification

Strict offline Windows JDK17/SDK36/Gradle9.6.0 (max-workers=2):
```
testDebugUnitTest :hardware:assembleDebugAndroidTest :phone-companion:assembleDebug :hud-renderer:extractNativeHostHeaders
```
BUILD SUCCESSFUL 1m33s; 402/402, zero failures/errors/skips. Final deadline-only app change recompiled and :app:testDebugUnitTest rerun BUILD SUCCESSFUL 42s, app 63/63. Module counts: app63, transport38, core18, assistant45, utility31, hardware92, renderer43, phone1, system21, bridge50.
- Native WSL exact integrated C++ with extracted pinned OpenXR and JNI headers and RX_REQUIRE_NATIVE_HEADERS=1: Debug and Release mailbox/frame/lifecycle/color/approval + actual TrackingSampler, 4/4 PASS.
- Gateway + S7 loopback replay 12/12, HEV provenance 5/5, UTF-8 scan PASS.
- RN independently verified 8 x 13 = 104 socket test executions on exact RN code, and separate PR repeat artifacts, see RN ledger. Integrated eight rounds still required. Prior Windows intermittent failures retained; not waived.
- Phone and standalone diagnostic assembled, not Puck full APK: Windows SDK has only NDK27; clean HEV requires Linux NDK29. No stale HEV reuse. CI must produce exact default, natural and phone APKs and standalone diagnostic with hash/cert/source evidence. No real provider calls.
- Public cert SHA256 dee8e80a12db624063c399a96536bfde366ec0211c51d824479f480e2f38d678 matches local Phone, standalone diagnostic, and retained M3 Puck/Phone APKs. This is historical update compatibility, not proof of currently installed package cert. S7 provisioning environment absent (PUCK and PHONE false, no values read). Do not use ephemeral CI APK to overwrite data. No new key or signature migration undertaken.
- Local immutable copies: D:/AuraHUD-S7-evidence-20261205/r3-integrated-5e5187ba8d2031e26c054e39e7e1c7a5f7af2274/. Only metadata in Git. Actual hashes in R3-INTEGRATED-HOST.json and S7 entry. No raw media or secrets.
- Whole integrated Linux CI and independent targeted review are required before full S7. The separately approved standalone R3-03 diagnostic can run while these gates are pending.

## All R3 issue dispositions (source corrections, not independent closure)

| ID | Owner | Integrated result | Remaining |
|---|---|---|---|
| R3-01 | RN | Source fixed; 32 real greetings, parallel health, bounded 72 preauth/64 data; lane Linux 8 rounds PASS | Real VPN DNS/HTTPS bursts and sustained resource use |
| R3-02 | RP3+RM | Prefix-only finalize under sealed exclusive writer despite uncertain camera/mic close, strict validation; retain quarantined resources and report salvage/error | Actual synthetic codec diagnostic and controlled capture error/release test |
| R3-03 | RP3/S7 | Expanded standalone EGL/AVC/AAC muxer/extractor diagnostic built; no relaxed validator | MANDATORY actual Android run, full decode, both uncertain-close cases |
| R3-04 | RM/operator | Top-level actions SHA-pinned, strict verification, profile version codes, native provenance; compatible historical debug cert observed | Exact CI green, operator-provisioned signer and installed identity, actual badging |
| R3-05 | RM | Korean text repaired; exact UTF-8 gate | Wearer/UI legibility |
| R3-06 | RN | Distinguish redacted identity vs positive contradiction after verified binding | Actual location/SSID loss/revoke |
| R3-07 | RP3 | Bound PCM ingress for 2s stall; no fabricated silence | Actual A/V recording load |
| R3-08 | RP3 | Timestamp reanchor and bounded corroboration; stale/unprovable remains fail-closed | Actual HAL behavior, A/V drift |
| R3-09 | RI3 | Production EOF drain uses real head and threshold; no estimated completion | Actual AudioTrack short tail/interrupt |
| R3-10a | RI3 | Actual controller + playback adapter tests fast 20s response and cleanup | Actual provider burst and audible playback |
| R3-10b | RI3 | Separate bounded PCM/control/visual congestion and counters | Slow relay/in-flight WS behavior |
| R3-10c | RI3 | Recoverable focus loss/denial with confirmed played head and release, revoke stays fatal | Actual AudioFocus/notification interruption |
| R3-11 | RP3+RM | No age-delete, preserve private recovered/retained; bounded idle retry and counts | Explicit storage-management policy; no automatic export |
| R3-12 | RN | Real UDP echo remains available after association close; permit reclaimed | Actual HEV/UDP cleanup |
| R3-13 | RX3 | Bounded optional tracking rearm, latest raster progress | Physical tracking recovery |
| R3-14 | RM+RX3 | CI actual nativeHostTest with required headers; WSL 4/4 | Exact clean Linux CI |
| R3-15 | RX3+RM | Exact preview identity, current focused complete submission receipt, arm only after receipt, F2 down/up, 7s deadline, invalidate changed/lost receipt, hold preview through operation and memo authorization; Managed fails closed | Real focused/clipped/hidden/reentry cases, optical perception is not proven by receipt; targeted privacy re-review |
| R3-16 | RN | Explicit incompatible magic diagnostic, no AUH3 fallback | Physical peer-version mismatch |
| R3-17 | RM | HUD and controls distinguish saved prefix/error vs failed/no file | Actual device error/status |
| R3-18 | RI3 | Gemini 400 ambiguous configuration; bare invalid request protocol | Actual approved provider errors |
| R3-19 | RP3+RM | First policy/permission/revoke stop reason before ledger stop; service stopping notification; original failure separate | Android policy timing/FGS visibility |
| R3-20 | RN | Saved exact Wi-Fi fallback only on Bluetooth availability failures, bounded deadline and no proof bypass | Actual BT bond/permission loss |
| R3-21 | RM | 45-minute CI budget | Measure integrated duration |
| R3-22 | RP3 | Late mic close after read returns once; poisoned lease not reset | Actual HAL hung read/late return |
| R3-23 | RN | Recovery UI reads persisted profile-bound state | Actual restart/provisioning |
| R3-24 | RI3 | Turn-scoped cancel, summary gating, explicit dropped requests | Actual provider event ordering |
| R3-25 | RM | Audio-release denial explicit; gate not relaxed | Wearer recovery feedback |

## Decision

No main merge. HOLD full S7 final candidate until exact full Linux CI success, targeted independent review of R3 changes (especially salvage/ownership/approval), operator-approved compatible signer and diagnostic pass. S7 uses one pinned source and exact matching artifact identity. See [S7](../../S7.md). Do not conflate 402 host tests with actual product acceptance.

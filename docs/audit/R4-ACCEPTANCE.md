# R4 acceptance / S7 handoff

Repository Superl3/Aura_HUD; branch integration/r4-acceptance; production source **6ca1f5d20e5a03a3d2efc33a10cc261bc775484e**. [PR #36](https://github.com/Superl3/Aura_HUD/pull/36) targets integration/r3-integrated-review. Reviewed predecessor 62de850305968fb2724d418f9f3554f5bdd29ca8 (PR #35); unchanged independent [R4 report](../reviews/R4-TARGETED-INDEPENDENT-REVIEW.md) and [evidence index](../reviews/R4-AUDIT-EVIDENCE-INDEX.md) from 38eaec9d439c9160478e708d056da9507e047783. Both ancestors, audit blobs verified unchanged. The PR #35 tree was included by fast-forward, not reimplemented or merged from individual lanes. The original R3 baseline, audit branches, lane worktrees and main remain unchanged.

## Disposition

R4 identified no newly proven P0/P1. All reported focused corrections now implemented. R4-04 points S7 to the current source and Stage0 evidence. Full production acceptance/installation remains separate from host and synthetic diagnosis. No new feature expansion, no claims of actual optical or real provider acceptance.

| Finding | Exact correction at production source | Evidence / remaining boundary |
|---|---|---|
| R4-01 | Bounded independent ordinary nonfragmented MP4 metadata reader for unknown-span recovery: moov <=8MiB, at most 262144 samples/track, stsz/stsc/stco or co64/stts consistency, per-chunk byte ranges inside mdat, last sample span/size checked against actually readable extractor tail; unsupported layouts remain private; no relaxing known live 5ms PTS gate. Reuse sample buffer. | Host exact last AVC stsz mutation at offset2375, false EOS, original fixture. Actual Android normal + corrupt-terminal negative passed. No claim of full production payload integrity or arbitrary MP4 support. |
| R4-02 | Finish safe classification of one already inspected orphan even if 2s scan or 2.5s caller budget expires. Worker still owns CameraOwnership, does not enter another inspection after deadline; no deletion, no implicit export. | 2100ms actual-file validator returns then rename, late caller timeout while gate held and exact bytes preserved, no repeated slow-file starvation. Host tested; actual Android latency remains device evidence. |
| R4-03 | LOCAL creation retry only on fresh successful begin, at most two retry attempts, no per-frame retry, no second session, unsupported/ambiguous failed output not reused. Recover head/hand only from fresh local handle; existing hand quarantine rules unchanged. | Actual TrackingSampler fault injection Debug and Release; initial failure, recovery, cap and unsupported. Physical tracking/reentry still Stage4. |
| R4-04 | New S7 entrypoint pins production source, latest diagnostic hash and CI and signing record. Old failure pin historical. | [S7.md](../../S7.md), latest retest and host evidence. |
| R3-19 remaining | Channel creation only at explicit capture reservation, runtime policy read never recreates missing channel, revocation/permission/importance checks remain. | App regression deletes channel and observes four runtime polls with POLICY_STOP and no recreation. Real API34 policy timing still Stage1. |

## Verification

[Host evidence JSON](R4-ACCEPTANCE-HOST.json). Strict offline Windows Gradle 9.6.0/JDK17/SDK36: testDebugUnitTest, :hardware:assembleDebugAndroidTest, :phone-companion:assembleDebug, :hud-renderer:extractNativeHostHeaders; 409/409, 0 errors/failures/skips, BUILD SUCCESSFUL. WSL actual native Debug/Release 4/4; gateway+S7 replay 12/12; HEV regression 5/5; UTF-8 gate PASS. R4 host exact source Push [47553467321](https://github.com/Superl3/Aura_HUD/actions/runs/47553467321) and PR [47553517995](https://github.com/Superl3/Aura_HUD/actions/runs/47553517995). Both previously audited PR #35 runs passed 405/405. Current run evidence below. Historical Windows intermittent SOCKS failures are not waived.

[Actual Puck R4-01 retest](../../evidence/stock-device/s7/S7-R4-01-RETEST.md): **DEVICE_VERIFIED, standalone synthetic scope**. Exact diagnostic APK efac430060cb71b5903f82d954ddc54d5b65dd6a9e5924a6440acc8271a94b3e, 47,856,953 bytes, same local test public cert. Five exact AVC75/AAC23 counts including extractor, declared table, accepted writer counts and decoder EOS; original fixture and corrupt-terminal negative, salvage, collision and both unconfirmed-close flag cases; cleanup PASS. Complete retained runner output checked. Install only existing diagnostic package via queue, no actual camera/mic/provider or production replacement. Do not rerun Stage0 without a relevant source change or evidence gap.

## Exact CI / paired artifact record

**Exact production CI PASS, push and PR** (source 6ca1f5d). Actual push artifacts downloaded; all seven ZIP digests matched GitHub metadata, APK bytes matched build-info, full test XML 409/409 and Linux repetitions 104/104 (8 rounds x 13). Both workflows finished successfully including full native/HEV/package/natural profile gates. [CI evidence JSON](R4-ACCEPTANCE-CI.json) records all exact artifact IDs, hashes and counts. Do not install CI debug APKs (ephemeral certificate).

The local historical Android debug test key is reused for this **S7 compatibility candidate only**, using the explicit auraS7Signing profile and process-scoped environment; no new key, secret disclosure or persisted credentials. Public certificate SHA256 dee8e80a12db624063c399a96536bfde366ec0211c51d824479f480e2f38d678. This is not a release signing key or proof of the current installed package signer. Operator remains responsible for accepting this test signer and approving the device interval.

Windows offline Gradle assembled both default applications at the pinned production source using :app:assembleDebug :phone-companion:assembleDebug -PauraS7Signing=true, BUILD SUCCESSFUL. Exact clean Linux CI HEV artifacts (from this source's successful default APK) were imported into this isolated checkout, without creating or modifying the receipt. Canonical Git input bytes were restored where Windows line endings differed; verifier checked all input and output hashes, ABI, license and receipt, and verified default/natural CI APKs plus the local packaged Puck APK. This is not a separate clean local HEV build, nor reuse of historical binaries. No dependency checks relaxed. SDK duplicate emulator directory and unable-to-strip native-library warnings were nonfatal and retained in local build log.

Local pair folder:
D:/AuraHUD-S7-evidence-20261205/r4-6ca1f5d20e5a03a3d2efc33a10cc261bc775484e/s7-local-test-pair/

| APK | versionCode / versionName | size | SHA256 |
|---|---|---:|---|
| AuraHUD-puck-default.apk | 16 / 0.5.1-r3-review | 59,925,157 | 1bd7c7a505c006292666fd4885f978447d94386e68005530be6226af20dade88 |
| AuraHUD-phone.apk | 16 / 0.5.1-r3-review-companion | 7,570,207 | 9eb97b867bab611e4c71f79e146ce78934eddd7c05db96ba09f8744f0ea14c28 |

Both APKs apksigner v2 PASS, exact expected certificate, package identity confirmed, manifests inspected, Puck HEV verify-apk PASS. Version strings intentionally retained (no source/profile bump); SHA and APK hashes are authoritative. [Pair evidence JSON](R4-ACCEPTANCE-APK.json). Local package files and manifest/cert/badging evidence retained outside Git; no binary/key committed. Natural trial code17 CI validated but not locally signed or installed; default first.

**Stage1 package preparation complete; installation compatibility remains unconfirmed** until current installed public certificates/version are observed during an available approved device interval. Do not install if signer mismatches or installed version is higher. No main/release merge.

## Remaining S7 physical gates

Production Puck and Phone current installed cryptographic cert/version not re-confirmed: later queue requests rejected stale after successful diagnostic; no raw ADB fallback and no unsupported private APK path bypass. Do not assume current devices still match historical test cert. No production install in this task. Existing local debug keystore public certificate confirmed matches historical and diagnostic certificate; initially no explicit S7 environment provisioned. Only prepare test artifacts with the existing local test key; no release key creation, permanent environment/key migration or key/password disclosure. Actual update requires matching installed identity and separate available device interval; no uninstall/downgrade/data clear.

Start [S7.md](../../S7.md) Stage1 after compatible signed pair, exact CI and focused delta evidence accepted. Actual real camera/mic and FGS, live AI/provider (separately approved), optical HUD/approval/gesture, phone and VPN payload/recovery, 5min then up to30min A/V remain not tested on this production source. Do not run external AI before explicit model/account/cost consent. Stage0 complete; no new broad audit requirement; main/release HOLD.

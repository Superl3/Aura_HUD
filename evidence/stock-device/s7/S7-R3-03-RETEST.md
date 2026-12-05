# S7 R3-03 corrective retest — 2026-12-06 KST

**Stage 0 DEVICE_VERIFIED / PASS on corrected source. Full product S7 remains HOLD.**

## Provenance

- Intake: `17f776b297fac6e18f2d43c0e1e647ec5ec9af19` (integration/r3-integrated-review).
- Original failed trial: [S7 evidence commit 4ade618](https://github.com/Superl3/Aura_HUD/blob/4ade618df65b71edfb54421e1ec35f3e69995799/evidence/stock-device/s7/S7-FINAL.md); preserved independently.
- Corrected source and built diagnostic: `8d1469742297f17c98f7718f882d176181921e77` on fix/s7-r3-03. This is not the old integrated APK or the exact old CI artifact.
- Local standalone APK: 46,657,666 bytes, SHA256 `bf2395e170ebabbbfab1e43e5183d292e1a9d0bc44abbfcac1196ef18985386d`. Installed hash matches. v2 signature verified, public cert SHA256 `dee8e80a12db624063c399a96536bfde366ec0211c51d824479f480e2f38d678`.
- Self-targeted io.github.superl3.aurahud.hardware.test / R2MediaInstrumentation, minSdk34/targetSdk36; no CAMERA, RECORD_AUDIO or INTERNET permission. Operator authorized independent diagnostic only. Dedicated Shubi task aura-s7-final-17f776b, revision guarded.
- Actual axrpuck API34. Existing N12 production APK hash before and after `95640f7e247b24d5698b57bc6aad988035bbedb688836eacca01f68157a54a6d`. No running production service observed. No production APK replacement, permission changes, real camera/mic input, network/provider calls, phone mutation, or main change.

## Reproduction and correction

The original 24,837-byte synthetic Puck file (SHA256 `dbc697d7c9dc6fc6f584157aba4ac4af31fad4f413b91d5ba529e5d7ce1e4e5b`) is included as the exact regression fixture in hardware/src/androidTest/assets/r3-03-synthetic.mp4. It is synthetic GL/zero PCM, not private media.

Actual Android MediaExtractor reports AAC first=1312 us, previous=2480687 us, last=2593062 us, declared end=2706812 us; remaining=113750 us, previous interval=112375 us. The old 100000-us predicate necessarily rejects it. The corrected validator uses the measured final readable sample and extractor EOS, verifies monotonic PTS, and for the extended tail requires the prior sample interval to corroborate the declared end within 5000 us (absolute 250000-us recovery ceiling). Ordinary 100-ms allowance remains; the authoritative live-muxer 5-ms span path is unchanged. This is a bounded recovery policy, not proof of exact sample duration, physical HAL cadence or complete production-media decode. Targeted independent review is still required.

The instrumentation now reports each stage and exception location; it deletes its own synthetic root and checks nonexistence BEFORE finish() on both success/failure. It verifies the old predicate on real Android, validates the exact fixture, rejects incorrect authoritative PTS and truncated MP4, then runs all original actual hardware AVC/AAC fault cases. The intentional irregular synthetic PCM cadence is retained as stress coverage.

## Results

- Host hardware unit tests: 95/95, 0 failures/errors/skips, offline Gradle build and assembleDebugAndroidTest SUCCESS. Initial two attempts failed before test execution because a malformed quoted Windows PATH token caused JVM ClassNotFoundException; process-local quote removal fixed it, no system environment edits.
- First device run: install success, runner reached all cases, first four successful decode reports visible; Shubi step stdout capped at 2048 characters, terminal result not independently visible. Do not count it as a full pass. Job 3ec3b8d0-4e68-4025-a9ff-4e19717ebc6a.
- Independent repeat without reinstall: complete stdout captured synchronously under Shubi device queue job 99d0e8e2-db68-4e73-89d5-ae18c4edbbe3. All five files decoded to actual Android decoder EOS (75 AVC / 23 AAC output samples per case); negative validation PASS; synthetic cleanup PASS; explicit terminal PASS; runner exit 0. See [runner](r3-03-02/runner.txt).
- Cache after both attempts contained only the original retained 02:04 failure file. Verified its exact hash and single-file directory, then removed only that synthetic file and its empty directory after preserving identical local and committed regression copies. Final diagnostic cache empty. No diagnostic uninstall; no production file deletion.

## Gate status

R3-03 standalone test: DEVICE_VERIFIED on corrected source only. Actual camera/mic failure injection remains NOT_TESTED (acknowledgements simulated); real view recording, FGS policies, AI/phone/AUH4, long sessions and wearer UX remain NOT_TESTED. Full product S7 is blocked until the corrected change is integrated, the exact new full CI and targeted independent review pass, and the approved compatible paired signer/other S7 prerequisites are established. Prior integrated CI is not proof of this new source. No release authorization or merge to main.

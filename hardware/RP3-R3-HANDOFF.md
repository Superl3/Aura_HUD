# RP3 ? focused R3 media remediation handoff

Base: 0678cd3451cc640baf9a85e35a89f8745c8b534c
Source repair: 807b7758e343e533989cf20d1011c53461ceded9
Lane: fix/r3-media -> integration/r3-remediation.
Scope: hardware media only, existing R2 implementation retained. No main, audit
snapshot, other lane worktree, application composition, provider, or device changes.
Original report verified 79386 bytes / SHA256 a747c472fd430ae2f5dbd70712a9b2d9651be673bb290d4350093478b8a18aa9.

## Dispositions

| ID | RP3 disposition | Production change / residual |
|---|---|---|
| R3-02 | FIXED_CODE candidate / DEVICE_PENDING | Actual runCapture finalization now calls finishCaptureRecording even when camera/mic close is unconfirmed. Independent exclusive RecordingWriterFence seals the single muxer writer; PREFIX_ONLY performs one nonblocking drain pass (no PCM enqueue/EOS) and stop + unchanged strict validation + no-replace commit. Camera/codec release is not inferred from muxer success; retain recorder/surface/failed handles, hold camera gate if closure or codec release uncertain. Mic lease stays poisoned after unconfirmed closure, independent of saving. Terminal phase FAILED, end CLEANUP_UNCONFIRMED, captureIssue original reason, finalizationIssue separate, completedFile only exact validated target. Busy writer cannot finalize or release. Test uses actual production finalization boundary and real MP4 fixture with platform stop/validate injection; diagnostic uses actual EGL/AVC/AAC/muxer/extractor. Device suppressed onClosed/dead-object tests pending. |
| R3-03 | DIAGNOSTIC_BUILT / DEVICE_PENDING (mandatory) | Kept strict first/sync/tail validation incl. 5ms live span tolerance. Expanded standalone R2MediaInstrumentation to run actual prefix-only finalize for both unconfirmed camera and mic flags with bound GL surface, verify no EOS and sealed writer, then decode both actual tracks. R2 EOS-failure and rename collision cases retained. Local exact APK identity/hash/cert/manifest in evidence/r3. No ADB/install/execution. Synthetic acknowledgement flags are not proof of physical camera/mic HAL faults. |
| R3-07 | FIXED_CODE candidate / DEVICE_PENDING | Default encoder ingress 128 x 20ms (2.56s, ~80KiB payload plus pending) covers 2s no-progress budget. Actual independent production PCM pump tested with timed reads, virtual 2s consumer stall and real IO worker blocked while 100 original chunks collected. No fabricated silence/drop/overwrite; sustained overflow remains explicit stop/salvage. |
| R3-08 | RISK_MITIGATED / DEVICE_PENDING | AudioTimeline keeps separate acquisition/encoder anchors. Five distinct advancing corroborated timestamps, <=2ms anchor agreement, bounded backlog <=100ms, plausible age, no backwards frame counter, re-anchor after large forward step; negative correction cannot rewrite accepted PTS. Gate outbound PCM while recovery pending; expose reanchors/pending/discontinuities. No reset of grant epoch or partial-read fence. Backwards/reset or unprovable HAL sample mapping remains fail-closed rather than pretending stale samples are fresh; requires actual HAL test. |
| R3-11 | FIXED_CODE engine / RM UI and retry pending | No age-based deletion of recorded orphan data. Aged complete readable files become private .mp4.recovered; invalid/unreadable/unknown become private .mp4.retained, no replacement or automatic export. Classified files no longer consume inspection budget; safe collision suffix. At most 64 matching entries/8 inspections/2s between-file scan budget, caller 2.5s wait. On timeout worker retains camera gate until actual return; no new media owner races it. Return timedOut/scanLimited/failed; no claim that vendor JNI can be preempted. Removed stays 0; counts per scan. Retained data consumes storage until explicitly managed; no deletion UI or policy bypass. |
| R3-19 | FIXED_CODE engine / RM FGS wiring pending | New stop(reason: MediaEnd) API and POLICY_STOP enum. First requested stop atomically latched before grant closure; permission/policy/revoke distinguishable from USER_STOP, capture issue retained if finalization or cleanup changes terminal reason. Existing stop() unchanged for explicit user action. RM owns service notification status and actual policy call sites. |
| R3-22 | FIXED_CODE candidate / DEVICE_PENDING | stopPcmWorker cancels and joins with 2s deadline; late completion schedules exactly-once close only after read returns, no concurrent AudioRecord release. Actual IO worker latch test checks no late PCM emission, close once, mic lease never reusable. Preserve failed release handles. Process-lifetime poisoned lease intentionally retained even if late close confirmed; late result diagnostic state/log, not lease reset. |

## RM integration contract (no app files changed by RP3)

1. Policy gate: call session.stop(MediaEnd.PERMISSION_REQUIRED) for missing required
   permission, session.stop(MediaEnd.POLICY_STOP) for disabled notification/FGS policy,
   and session.stop(MediaEnd.AUTHORIZATION_REVOKED) for actual grant revocation.
   Invoke before ledger.stop so first explicit reason is preserved. Keep no-arg stop()
   for actual user stop only. Allowed reasons USER_STOP/CANCELLED/PERMISSION_REQUIRED/
   AUTHORIZATION_REVOKED/POLICY_STOP; no arbitrary hardware error masquerading as stop.
   If phase STOPPING, update notification to stopping and distinguish unconfirmed release
   even when local recording saved. Camera release confirmed now includes codec teardown.
2. Exact saved file may accompany phase FAILED, end CLEANUP_UNCONFIRMED; never treat
   this as full capture success. Display completedFile, captureIssue, finalizationIssue
   independently and use existing path/approval export gate. Do not reopen poisoned
   camera/mic ownership or release it on a timer.
3. recoverAbandonedPartials(directory) remains sync/off-main, nullable. It transfers
   exclusive camera gate to bounded recovery worker. On timedOut, report unconfirmed
   work, retry only once gate is available; no overlapping scans. On null/failed/
   scanLimited allow a later idle retry rather than once-per-process suppression.
   Engine also attempts bounded recovery before a new recording. No auto-delete:
   explicitly disclose retained/recovered artifacts occupy app-private storage, not
   exportable. Counts are newly classified, not inventory; visible storage management
   requires operator-approved policy. No silent deletion. Existing removeAbandonedPartials
   compatibility API counts only resolved recovered files (removed=0).
4. New MediaState fields audioClockReanchors, audioClockRecoveryPending,
   microphoneLateCloseConfirmed; use recovery flags/clock pending/cleanup confirmation
   to surface truthful status. Late close does NOT unlock mic; session state may get
   a late diagnostic update after immutable completion, and log reports it. RI keeps
   actual-send consent/epoch checks, no stale replay, no counter reset across approval.
5. R2 max 30min/3GiB sample cap, single camera/mic ownership, fixed AI-ready surfaces,
   external grant split and strict validator unchanged. No changes to XR.

## Evidence

- Detached baseline regression source and exact output: evidence/r3/R3BaselineReproTest.kt.txt
  and baseline.txt. Original real ingress rejects 68/100 chunks during 2s stall;
  original timeline 100/100 stale after stable 400ms step; original recovery deletes
  aged synthetic partial. R3-02 and R3-22 original failure paths confirmed by source
  inspection, not a physical device reproduction.
- Windows JDK17 / SDK36 / Gradle9.6.0 strict verification and offline dependencies,
  sanitized process-only PATH. Targeted command:
  gradle --offline --no-daemon --max-workers=2 :hardware:testDebugUnitTest
  :hardware:assembleDebugAndroidTest :app:compileDebugKotlin
  Result: BUILD SUCCESSFUL; hardware 89/89, 11 new R3 tests; app Kotlin compilation,
  standalone diagnostic APK assembly and public cert verification PASS.
- Exact local diagnostic APK (NOT a production install): 46616314 bytes,
  SHA256 3ef7e73fb20f0f285b1663252b19d5c1fb41cccba3877e7369895246306ac450,
  public signer SHA256 dee8e80a12db624063c399a96536bfde366ec0211c51d824479f480e2f38d678.
  Package and target io.github.superl3.aurahud.hardware.test;
  runner io.github.superl3.aurahud.hardware.R2MediaInstrumentation;
  min API34 target36. See exact manifest/cert outputs in evidence/r3.
  CI retains its own independently signed artifact and SHA. No secrets read.

## Residual S7 gates (device operations not authorized in repair lane)

- R3-03: separate queued device lease and approved standalone diagnostic execution,
  confirm package/target and signer/hash, runner success and both track decode.
  Run before real recording. Do not weaken validator to pass. Check exact tail span
  and edit-list behavior. No real camera, mic, provider or production APK substitution.
- R3-02: actual camera close callback suppressed and AudioRecord stuck/dead-object;
  verify saved exact prefix or retained private bytes, original error and no new owner,
  actual decoder/ffprobe. Mic late return and indicator cleanup, codec failure/no EOS,
  no duplicate owner; native JNI may still block indefinitely (bounded polling
  deadlines are not a guarantee of native call cancellation).
- R3-07/08: actual encoder stall 500ms/2s, sustained stall and 30min A/V + AI,
  HAL timestamps/backlog/drift and epoch transition; verify no stale data and no
  artificial PCM. R3-11: force-stop and recovery, repeated bounded batches with
  retained data and timeout; confirm UI and low-storage policy with RM.
- R3-19: FGS policy and permission stop reason, truthful notification, no UI or
  permission changes in RP3. Final integrated clean Linux CI, targeted re-review,
  and S7 operator approval remain mandatory. No main merge. S7 HOLD.


## Full local suite at source SHA 807b7758e343e533989cf20d1011c53461ceded9

Command: gradle --offline --no-daemon --max-workers=2 testDebugUnitTest :hardware:assembleDebugAndroidTest :app:compileDebugKotlin --continue
367 tests, 366 PASS, 1 FAIL, 0 errors/skips. Hardware 89/89; wireless-bridge 42/42; app 47/48; all other modules PASS. BUILD FAILED because the RM-owned app test R2CompositionRegressionTest.idleStartupRecoveryCallsRealEngineAndDoesNotPublishRecoveredFile (line 113) still expects RECOVERED=0 REMOVED=1 RETAINED=0; actual RECOVERED=0 REMOVED=0 RETAINED=1. This is the intended R3 retention-policy change, not a waived test. RM must update its real-engine integration test to assert the old partial path is absent, aurahud-stale.mp4.retained exists with identical bytes, young/finished files intact, removed=0 and retained=1 (plus new status flags as appropriate); retain lastFile/export denial and busy assertions. Do not weaken tests or misreport retention as deletion. No app files changed by RP3. Standalone lane full CI may fail for this exact cross-lane expectation until RM integrates; final integrated green is mandatory. No other product failure observed. Remote CI pending at handoff commit; see PR Actions and follow-up verification.

# RI3 focused R3 realtime remediation handoff

- Base: `0678cd3451cc640baf9a85e35a89f8745c8b534c` (`integration/r3-remediation`).
- Product and regression commit: `c88efff0ecdc367a4a0468dcdb1ad04a27ef1689`.
- Branch: `fix/r3-realtime`. This document is a separate evidence commit.
- Scope: existing feature-assistant transport/controller, PuckRealtimePorts/M3RealtimeSession and **only the speaker/EOF section** of hardware/PcmAudio.kt; related tests. No mic/recorder implementation, shared build/CI, RM HUD approval, network, XR, frozen audit, main, device or provider changes. RP3 may also edit the mic section of PcmAudio.kt; preserve both non-overlapping changes during integration.
- Read R3-REMEDIATION.md and original R3-INDEPENDENT-REVIEW.md at the exact intake. Do not remerge R2 lanes.

## Assigned findings

| Finding | Disposition / correction | Host verification and residual |
|---|---|---|
| R3-09 | MITIGATED, DEVICE_PENDING. PcmSpeaker lowers the streaming start threshold to one frame at EOF on API31+ when the measured head has not reached the written frame count; keep the existing 2s bounded wait and cancellation gate. Do not use stop/flush to infer presented samples (both reset the head), pad PCM, or certify a stalled head. | Ri3PlaybackDrainTest: 3-frame odd tail, incomplete measured head, exact completion, timeout, revocation. Uses actual production EOF routine with injected Android edge. On Puck run short/odd-frame tails and >10s output, route changes and notification interruption. Actual mixer/driver reaction to threshold change is unverified. |
| R3-10a | FIXED_CODE (test gap). Compose production RealtimeController and PuckRealtimePlayback, with synthetic device sink and wire only. Confirm head + release + generation before declaring completed output reusable. Preserve primary failure across cleanup; non-cancellable join, one release, no competing item. | Ri3RealtimeCompositionTest.twentySecondBurstThroughControllerAndActualPlaybackAdapter (300 x 3200 = 960000 bytes, 20s virtual sink, dispatch only after drain), secondItemInSameResponseFailsClosedAndOwnerReleasesOnce, focus/unknown-head/revoke cases. Physical AudioTrack head/focus and actual provider lifecycle remain S7. |
| R3-10b | MITIGATED. GatewaySocket retains 384000-byte required TX cap, 320000-byte optional visual cap with existing 32000 prequeue admission. New PCM-only cap 96000 bytes; conservatively omit live PCM until queue has fully drained after accepting an image. Congested frames counted in omittedAudioFrames and congestedAudioFrames, resampler reset; no queued retry or stale replay. Required control is still fatal if genuinely rejected; no reordered accepted WS frames. ApprovedRealtimeTransport gates all three send paths. | Actual controller + GatewaySocket with simulated stalled OkHttp writer: maximum synthetic JPEG queued, 120 PCM frames omitted, cancel/delete accepted, one fresh PCM append after queue drain; revocation closes socket. GatewaySocketTest.pcmBudgetAndImageHoldNeverConsumeControlReserve tests independent caps. Physical throttled relay/OkHttp in-flight bytes are unverified; queueSize is not a network delivery/ack metric. |
| R3-10c | FIXED_CODE, DEVICE_PENDING. Duck explicitly requests pause rather than automatic duck. Focus loss, focus denial and local cancellation with confirmed head/release reconcile as local turn interruptions (AUDIO_FOCUS_LOST/AUDIO_FOCUS_DENIED/CANCELLED); cancel active response, truncate measured head, reject queued tools, retain approved session. Revoked sink is CONSENT even if an outer snapshot still looks true; never cancel/truncate after revoke; unknown head or unconfirmed release and BUSY/OUTPUT_ERROR remain fatal MEDIA. No replay or automatic paid retry. | Ri3RealtimeCompositionTest.focusLossWhileGeneratingDoesNotKillSessionAndNextTurnPlays, focusLossAfterResponseDoneStopsTailAndDiscardsQueuedTools, focusDeniedAndSinkCancelledAreLocalOnlyWhenHeadAndReleaseConfirmed, revokedSinkNeverSendsTruncateEvenIfOuterConsentSnapshotStillTrue, manualInterruptAfterSinkRevokedCannotSendEvenBeforeNextTick, revokeWithUnknownHeadPreservesConsentFailureAndFinishesOnce, unknownHeadOnFocusLossFailsClosedWithoutInventedTruncate. 53ms/23ms actual synthetic sink head, not written count. Real AudioFocus duck/loss and headset route still S7. |
| R3-18 | FIXED_CODE. Gemini HTTP400 remains ambiguous key/configuration, displays accurate Korean/English label; bare provider invalid_request_error maps PROTOCOL, explicit configuration remains CONFIGURATION. Fatal auth/model/network/configuration failures are not masked by cancel. | Existing actual GeminiHttpTransport test includes 400, no private error body read; GeminiProviderTest.gemini400DoesNotPretendKeyOrConfigurationIsKnown and Ri3RealtimeCompositionTest.bareInvalidRequestIsProtocolNotConfiguration. Actual provider diagnostic messages still unverified (no calls). |
| R3-24 | FIXED_CODE. Turn-token-scoped manual interrupt, one acceptance per active turn. Cancel-pending has explicit status flag and THINKING phase until response.done; reject summary if cancellation pending, no commit, speech active or summary already outstanding. Do not consume an old interrupt as cancellation of a new committed turn; accepted request cancelled before creation or superseded queued commit increments droppedRequests and CANCELLED. No automatic retry. | Ri3RealtimeCompositionTest.summaryCannotBeAcceptedDuringCancelPending, repeatedInterruptDuringCancelCannotSwallowNewCommit, newerCommitSupersedesQueuedQuestionWithExplicitDropCount. RM can display new status counters/flag; existing phase/issue label still truthful. Actual provider event races / wearer interaction remain S7. |

## Exact base reproduction

Windows JDK17 / Gradle 9.6.0 / SDK36 with strict existing locks and verification; no dependency changes.

- Initial composition test run failed at Android JSONObject stub (test environment, not evidence of product failure); use existing Robolectric API34 runner. Four tests then ran against unmodified production code on the intake, and all four intentionally failed:
  - bareInvalidRequestIsProtocolNotConfiguration: expected PROTOCOL, got CONFIGURATION.
  - summaryCannotBeAcceptedDuringCancelPending: summary incorrectly accepted.
  - focusLossWhileGeneratingDoesNotKillSessionAndNextTurnPlays: expected one response.cancel, got zero.
  - repeatedInterruptDuringCancelCannotSwallowNewCommit: duplicate interrupt incorrectly accepted.
- Separate detached worktree at exact intake, actual controller+GatewaySocket slow queue test with only new congestion counter assertion removed: initial test timed out because producer blocked after session termination; added explicit assertion after each PCM send so baseline failed deterministically: `session failed after PCM frame 91: BACKPRESSURE` (zero-based index; 92nd frame).
- Baseline commands: `gradle --offline --no-daemon --max-workers=2 :app:testDebugUnitTest --tests '*Ri3RealtimeCompositionTest'` (four original baseline-compatible cases); `gradle --offline --no-daemon --max-workers=2 :feature-assistant:testDebugUnitTest --tests '*GatewaySocketTest.actualControllerAndSocketReserveControlUnderSlowVisualQueue'` (baseline-compatible assertions). Product sources were unmodified for these red runs; both exit 1.

## Local green, exact product commit

```text
gradle --offline --no-daemon --max-workers=2 :app:testDebugUnitTest :feature-assistant:testDebugUnitTest :hardware:testDebugUnitTest
BUILD SUCCESSFUL
app 61/61, feature-assistant 45/45, hardware 81/81 = 187/187; failures/errors 0
python -B tools/audit/s7/replay.py
12/12 PASS (includes 8 gateway tests, all synthetic loopback)
git diff --check
PASS
```

All pre-existing R2 module tests retained; new app composed test uses Robolectric's real JSON, not a separate fake playback port; only synthetic sink and wire. New GatewaySocketTest runs production controller + socket with fake OkHttp writer edge, not a physical relay. EOF test calls actual drain routine with simulated head; not device acceptance.

## Integration notes

- Retain R2 2.88MB ring, 8MB/4096 inbound socket cap, mic/camera consent+epoch, half-duplex capture-time gate, cost limits, no automatic provider reconnect/retry, and RM's fresh affirmative tool approval. No change to native OpenXR.
- New RealtimeStatus fields: congestedAudioFrames (subset of omittedAudioFrames), cancelPending, droppedRequests. No enum phase change; cancel-pending uses THINKING. Existing HUD issue label can show new focus reasons; optional RM diagnostic display must not authorize tools.
- Android official AudioTrack reference (API31+ setStartThresholdInFrames, playback head reset by stop/flush): https://developer.android.com/reference/android/media/AudioTrack . EOF correction is a mitigation pending physical playback. No provider calls, credentials, deployment or ADB.
- Remote CI will be identified by exact PR head/run in PR evidence. S7 remains HOLD until RM's merged Linux and device/signer gates pass. This is lane evidence, not release approval.

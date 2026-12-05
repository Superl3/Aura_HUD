# U — Natural interaction and expanded HUD handoff

Baseline: 4b8019419dc2c947ae84d814ec0f2ed063aea270; branch feature/u-natural-ux;
PR #15 -> integration/m3-ai-media. No main merge. This handoff describes U's
independently tested source and integration boundary, not a device release.

## Implemented in U

- Preserve the calibrated S6 head-up toggle and the legacy debug profile.
  Natural hand interaction and wrist invocation are separate explicit opt-ins.
- Same-frame anatomical geometry: full valid/tracked head position and
  orientation; PALM, WRIST, INDEX_METACARPAL, LITTLE_METACARPAL, MIDDLE_TIP,
  RING_TIP, LITTLE_TIP plus existing valid/tracked thumb/index positions.
  All in the same LOCAL space and same locate/frame/generation. No eye gaze,
  forearm tracking, or invented joints. A two-tip-only frame cannot arm U.
- Oblique palm in view, open dwell 300 ms, pinch dwell at least 120 ms;
  release commits exactly one SELECT or horizontal NEXT/PREVIOUS. Both hands
  use the same mapping. Palm displacement rather than thumb-tip motion
  measures drag. Ambiguous/intermediate displacement, large orthogonal
  motion, head movement, competing hands, loss, stale frame and permission
  or generation changes cancel. No media or network action is emitted.
- Watch-like transverse wrist/dorsal pose in the head direction: left ->
  DASHBOARD, right -> QUICK_MENU, 650 ms dwell, one-shot until neutral
  rearm. No arm or gaze capability claim. Suppress only competing nod BACK
  during wrist interaction; keep independent head-up detection.
- Exact frame envelope in NativeTrackingMailbox. Small immutable geometry
  subset copied at ingress, bounded queue, epoch/revision rejection, no
  old-frame joint lookup, overflow discontinuity. The only U changes in
  LiveHardware are the tracking packet consumer and exact-receipt filter.
  No media/factory/manifest/Gradle/common contract ownership changes.
- Fixed-position feature icons/grid for rotations of the canonical menu;
  custom orders preserved; first supplied item remains the Utility selection.
  Up to 12 cells; dashboard uses narrow glance area, expanded pages full
  safe texture area, reading/captions/notification layouts, no black panel.
- Independent localized recording, transmission, microphone, AI activity,
  and network status; UNKNOWN distinct from OFF. Gesture stage/result and
  input-limited feedback, actual detector state only. No animation, no
  per-pose rasterization; page equality preserves texture upload avoidance.
  The existing 1024x512 texture and Native VIEW quad remain unchanged.

All distance/angle/time thresholds are initial engineering values, not
measured user calibration. Oblique rather than frontal palm is a mitigation
for Android XR system palm-pinch conflict, not a verified resolution.
No changes to dirty test/s6-palm-ux or other sessions' worktrees.

## M3/X integration — exact interfaces

U owns the following public APIs in package io.github.superl3.aurahud.hardware:
- PinchConfig(enabled=true, naturalInteraction=true, wristInvocation=true).
  Do not enable in normal production before S7. Retain S6 GestureConfig
  calibration and validated look-up parameters. Managed does not supply
  same-frame full geometry; keep its explicitly configured fallback.
- NaturalTrackingSink : NativeTrackingSink, with
  onTrackingFrameWithJoints(frame: NativeTrackingFrame,
    left: Map<String, NativePoseSample>, right: Map<String, NativePoseSample>).
  LiveHardware.nativeTrackingSink(token) retains its existing return type;
  its returned sink implements NaturalTrackingSink. Absent hand => empty map.
  Extra map entries are ignored. Preserve the original independent flags.
  Send exactly one expanded callback per frame, not legacy plus expanded.
- TrackingSnapshot.naturalGesture / wristGesture. NaturalGestureReceipt
  contains actual side, kind, exact receipt time. WristGestureReceipt contains
  side, target, exact receipt time. Keep generation identity from snapshot.
- NaturalHudRouting.hand(event, snapshot, expectedGeneration, nowNanos,
  state, owner, selectionIsNavigationOnly) -> InputEvent? and
  NaturalHudRouting.wrist(snapshot, expectedGeneration, nowNanos) ->
  WristHudTarget?. Instantiate once per current composition. Use fresh
  hardware snapshot and actual current generation, foreground and lease.
  Old S6 kind->hand mapping must NOT be used for natural mode.
  Hidden hand SELECT cannot wake; assistant active gesture selection blocked.
  Default menu select only NOTIFICATIONS/MEMO/TELEPROMPTER. M may explicitly
  allow other features ONLY when selection opens navigation UI and never
  starts capture, external transfer, recognizer, recording or assistant submit.
  Explicit consent/control path stays separate. A wrist request is only a
  dashboard or quick-menu navigation; M executes it at most once. Add
  M-owned showQuickMenu (utility.openMenu + current ownership sync); no
  synthetic SELECT/TOGGLE chain, no duplicate action and no media start.
- NaturalGestureFeedbackPresenter.recordHand / recordWrist with actual
  accepted routing outcome, current(snapshot,now,locale) -> NaturalFeedback.
  Map tone by enum name into renderer HudFeedbackTone; never record detector
  success as routed success. Reset on lifecycle/generation transition.

X's inspected development interface FullHandTrackingSink (renderer-local,
not yet a submitted shared contract at time of writing) can be adapted in M3:
```kotlin
val target = hw.nativeTrackingSink(token) as NaturalTrackingSink
val bridge = object : FullHandTrackingSink {
    override fun onTrackingStarted(s: NativeTrackingSession) = target.onTrackingStarted(s)
    override fun onTrackingEnded(g: TrackingGeneration) = target.onTrackingEnded(g)
    override fun onTrackingFrame(frame: NativeTrackingFrame) = target.onTrackingFrame(frame)
    override fun onTrackingFrameWithJoints(frame: NativeTrackingFrame,
        left: NativeHandJoints?, right: NativeHandJoints?) {
        fun map(joints: NativeHandJoints?) = joints?.let { j ->
            NativeHandJoint.entries.associate { it.name to j[it] }
        }.orEmpty()
        target.onTrackingFrameWithJoints(frame,map(left),map(right))
    }
}
```
This is the integration example, not a claim that X's unfinished local
implementation has been merged or tested. If M3 chooses a shared frame with
joint fields, adapt that exact same-frame packet rather than introducing a
second XR session or side table.

Renderer package io.github.superl3.aurahud.renderer:
HudGestureFeedback(label, detail, tone, activity: HudActivityStatus?).
Existing NativeHudHost.render(state, feedback) remains compatible.
Map P/I/E3 **observed** current provider states (not selected feature,
requested action, granted consent, or configured credential) to
HudActivityStatus(recording, transfer, microphone, ai, network).
All defaults UNKNOWN. Enum definitions in HudActivityStatus.kt.
Example: locally recording, no external transmission, microphone active,
AI speaking, network offline are independent labels, not inferred from each
other. M may pass status-only feedback (default label/detail empty).
Hidden remains no page, pause/failure no stale page, no renderer-owned
deadline. If media continues with HUD hidden, M's foreground service and
Android privacy/notification indication must still represent actual state.
U does not implement service, permission or consent policy.

## Verification and evidence

Previous a8603890 passed push CI 47470322251 and PR CI 47470325970.
Windows local 883fbfddd4f3f08d369381fc02bc0e91e261da58:
Gradle 9.6.0 (verified official distribution digest), JDK 17, SDK36:
testDebugUnitTest :app:assembleDebug :phone-companion:assembleDebug
182 tests, 0 failures/errors/skips; both debug APKs built.
Exact local artifact SHA256 on that intermediate source:
- Puck a5f70a59b40fd53b06a36236aabf3142d797439b72b46a8a2772c0fe7c92bf9b
- Phone 2bb71b8d9b82f91e13bbd1b2fa54d7957664cc222202dca836336c91d155d41a

First Windows test executor failed before test execution because inherited
PATH produced a java ClassNotFoundException for Files\\Sunshine; retry with
process-local SDK/JDK/system-only PATH and Java options cleared succeeded.
No global environment or device change. Latest head results recorded on
PR #15 with exact source SHA, runs and artifact identity; do not apply prior
PASS to an untested later head. The tests verify synthesized geometry and
lifecycle, not human gesture accuracy or optical quality.

## S7 physical gate (NOT_TESTED on U)

S7 is the physical-device test owner. Confirm lease and exact M3+X+U build
SHA/artifact, device identity and APK digest before installation; preserve
user data. Use only approved synthetic notifications/media tests. Confirm
current frame/epoch, head/hand permission, original calibrated head-up
and native optical stability first. No raw coordinates, pose history,
images, audio, personal text or keys in evidence logs.

| Trial | Repeats / target | Record |
| --- | --- | --- |
| Head-up toggle | >=20, >=95% | visible transition, duplicates, latency |
| Left/right SELECT | >=20 each, >=95% each | exact one release action, no hidden wake |
| Left/right NEXT and PREVIOUS | >=20 each direction/side, >=95% | stable cell focus, no SELECT |
| Left/right wrist | >=20 each, >=95% each | correct view, one-shot, release/rearm |
| Hand switching and two-hand conflict | >=20 each | safe cancel, no duplicate/old owner |
| Loss/reacquisition, permission and session replacement | >=20 across scenarios | no old receipt, no post-loss action |
| 30-minute normal movement | <=1 false HUD wake | pick up items, natural head movements, walking safely |
| System palm-pinch conflict | repeat both hands with stock launch gesture | Android XR launcher vs HUD, focus loss |
| Korean/English optical review | dashboard, menu, notification, captions, teleprompter | no black panel, edge crop, footer, reading fatigue |
| Media indicators | approved record only, AI only, both, stop/revoke/network loss | independent truthful state, no unapproved starts |

Acceptance: zero accidental recording/external transfer across all trials.
Record attempts/successes/false actions, actual runtime states, time window,
device/build/CI identity and wearer observation; no success-rate claim
from synthetic tests. S6 already verified head-up on earlier exact APK,
not this U candidate. Real M3 integration, status source wiring, full
hand ABI, optical FOV/placement tuning and S7 physical acceptance remain
separate gates; do not merge main or call this a device-complete release.

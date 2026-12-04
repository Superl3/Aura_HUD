# S6 physical input and gesture trial

## Prior installed probe
Commit ad3ced46e9c2b29e804c655b239fe8b42c447732, APK SHA-256
42fae00f7cfe0ea63e2dc247076101a323a32b8fb1ac65a7cd688c05981e3ab9.

User performed pad taps/swipes/hold, pinches and head movements. Actual probe logs:
- 06:53:35 TRACKING mode=HIDDEN gen=false head=UNKNOWN orientation=false hand=UNKNOWN hands=0
- 06:53:37 TRACKING mode=HIDDEN gen=true head=AVAILABLE orientation=true hand=UNAVAILABLE hands=0
- 06:53:41 TRACKING mode=HIDDEN gen=true head=AVAILABLE orientation=true hand=AVAILABLE hands=2
- 06:54:17 TRACKING mode=HIDDEN gen=true head=AVAILABLE orientation=true hand=UNAVAILABLE hands=0
- 06:54:19 TRACKING mode=HIDDEN gen=true head=AVAILABLE orientation=true hand=AVAILABLE hands=2

Valid native tracking samples reach B's live consumer; hand loss/recovery observed.
No MotionEvent rows were recorded during this user interaction. Device was awake,
Native MainActivity resumed, both tracking permissions granted. Physical touchpad
mapping remains NOT_TESTED, not proof of hardware failure. Android InputReader
identifies IQS9150 as MOUSE | TOUCHPAD; ordinary-app evidence is distinct from the
Native Full Space event path. XREAL AURA is KEYBOARD | DPAD | JOYSTICK.
No raw coordinates, descriptors, raw keys, personal text or pose history retained.

## Explicit debug trial
Build with -PauraS6Gestures=true. Normal builds retain disabled gestures and
diagnostic logging. Native only; Managed fallback remains unchanged.
- Stable fresh full pose for at least 1.2 s, absolute pitch <=20 degrees, span <=4 degrees.
- Calibration is scoped to current native tracking generation; B clears on reference
  change, permission change or session end. Re-arm requires fresh stable samples.
- Look up 25 degrees relative to neutral for 350 ms: TOGGLE; nod down 22 degrees,
  hold 350 ms and return within 1000 ms: BACK.
- Open hand dwell then pinch dwell 120 ms; left NEXT, right SELECT. Existing
  loss, dwell, duplicate and age gates remain. Calibration resets partial pinches.
- No gesture-triggered microphone start/restart or external assistant submission.
- Keyboard escape/menu fallback retained; no inferred physical pad mapping or
  pointer capture forced. Additional known navigation-key categories logged only
  in explicit debug profile.
- Full local Gradle trial suite: 154 tests, 0 failures/errors/skips, both APKs built.
  New tests: calibration freshness/continuity, explicit calibration/generation
  reset, nod BACK, left/right mapping and pinch reset.
- Actual gesture recognition and navigation remain NOT_TESTED until user trial.

## First gesture trial: user-visible wake failed (8278693)
The user completed the neutral pose and look-up steps but saw no HUD/menu.
Logs showed CALIBRATION_ARMED and HAND_TRACKING SELECT with before=HIDDEN
after=HIDDEN, without an accepted HEAD_GESTURE TOGGLE. OpenXR also changed
focus and restarted during the trial; its cause is not established.
Follow-up debug profile maps a valid right pinch SELECT on HIDDEN to TOGGLE
at the composition boundary once, independent of head calibration.
First successful calibration displays the dashboard once per activity,
without extending the normal idle policy or repeated auto-wake on tracking
recovery. The look-up sensitivity trial uses 16 degrees and 250 ms dwell.
Reject stale/lost tracking and assistant gesture actions other than BACK/TOGGLE.
Added two composition regression tests. Local full trial build PASS; new
physical recognition/visibility remains pending user verification.
User requested removing previous test apps: four com.aurahud.stock diagnostic
packages removed, current io.github.superl3.aurahud and unrelated apps retained.

## Second gesture trial: visible navigation (3ffe8d9)

Installed APK SHA-256 77672518233369fa864518fb9aad1adae5f5a4f80595c97aa80fbec02261f782 matched.
User confirmed HUD appeared with right-hand pinch.
Sanitized device logs from Dec 5:
- 07:27:07.499 CALIBRATION_ARMED; 07:27:07.584 READY_FEEDBACK mode=DASHBOARD.
- 07:27:09.935 HAND_TRACKING SELECT: DASHBOARD -> MENU.
- 07:27:12.832 HAND_TRACKING SELECT: MENU -> ACTIVE.
- 07:27:20.750 HAND_TRACKING NEXT: ACTIVE -> ACTIVE.
- 07:27:23.590 HEAD_GESTURE TOGGLE: ACTIVE -> HIDDEN.
- 07:27:25.940 HEAD_GESTURE TOGGLE: HIDDEN -> DASHBOARD.
- 07:27:30.738 HAND_TRACKING SELECT: DASHBOARD -> MENU.
- 07:27:30.896 HEAD_GESTURE TOGGLE: MENU -> HIDDEN.
- 07:27:35.202 HEAD_GESTURE TOGGLE: HIDDEN -> DASHBOARD.
- 07:27:40.451 HEAD_GESTURE TOGGLE: DASHBOARD -> HIDDEN.
Actual right-hand menu/selection, left-hand NEXT receipt, and head-up toggle are
log-backed. User confirms visible output. The first logged right-hand pinch
followed automatic ready feedback, so HIDDEN -> DASHBOARD specifically by
right pinch remains to be isolated. NEXT within MENU, nod BACK, intentional
versus accidental head toggles, idle timeout under real interaction, and
physical touchpad attribution remain open. No claim of complete input calibration.
Local debug trial: 156/156 tests, both APKs built; CI push 47437031493 and PR
47437043221 passed on 3ffe8d9. S6-only build profile; normal production gesture
defaults have not been enabled. No installation or source-code changes in this
evidence-only follow-up.

## Gesture feedback trial
User requested feedback showing which gesture is being recognized; reported
the preceding navigation trial roughly worked. The S6-only build now exposes
read-only head/pinch detector phases from B, not another gesture detector.
M displays hold, return-forward, ready/rearm, routed action recognition
(1.3 s maximum), and blocked-input/tracking-loss status in the original HUD
header. A uses the existing quad/texture with the original vertical row budget.
Feedback does not wake a hidden HUD, extend idle, start media, bypass C/M state
ownership, or reuse a previous generation receipt. Current per-hand validity
is checked when routing a pinch. A presentation-only refresh revalidates C2
companion state. Status refresh is bounded and page equality prevents identical
texture uploads. No additional pose/coordinate persistence or logging.
Full local opt-in build: 162/162 unit tests, both debug APKs, six new tests.
Physical header legibility, timing and user-perceived feedback are NOT_TESTED
until the new APK is exercised on the stock device.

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

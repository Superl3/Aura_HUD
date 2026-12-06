# S7 wearer trial — S6 baseline
Device: Puck-A; no hardware identifiers or private text retained.
Source SHA 4b8019419dc2c947ae84d814ec0f2ed063aea270
Installed APK SHA256 db38b5311a39263235398d2fe2c85549d13f5b7b57fe022901ef435df34f5310 (previous checkpoint; no replacement during trial).
M3 candidate unavailable; integration/m3-ai-media still initial SHA on last remote check.

## Sanitized log excerpts (device local time, Dec 5)
11:56:11.709 TRACKING_SUPPORT head=1 hand=1
11:56:11.711 SESSION_READY_FOR_EVENTS; session transitions 1,2,3,4,5
11:56:13.312 TRACKING mode=HIDDEN gen=true head=AVAILABLE orientation=true hand=AVAILABLE hands=2
11:56:15.077 CALIBRATION_ARMED
11:56:15.165 READY_FEEDBACK mode=DASHBOARD
11:56:31.356 TRACKING mode=HIDDEN (idle)
11:56:42.848 NAVKEY kind=CONTROLS; state 4; ControlsActivity resumed in Home Space
11:58:08.283 TRACKING mode=HIDDEN gen=false; CALIBRATION_WAIT
11:58:08.321 STATE 5; MainActivity resumed
11:58:10.039 CALIBRATION_ARMED
11:58:25.379 INPUT source=HAND_TRACKING kind=SELECT routed=TOGGLE before=HIDDEN after=DASHBOARD
11:58:52.474 NAVKEY kind=SELECT; 11:58:54.308 TRACKING mode=MENU
11:59:36.669 NAVKEY kind=TOGGLE
11:59:38.332 TRACKING mode=DASHBOARD
11:59:39.079 NAVKEY kind=SELECT
11:59:40.333 TRACKING mode=MENU
11:59:41.575 NAVKEY kind=NEXT
11:59:41.701 NAVKEY kind=SELECT
11:59:42.334 TRACKING mode=ACTIVE
11:59:53.993 INPUT source=HAND_TRACKING kind=SELECT routed=SELECT before=ACTIVE after=ACTIVE
12:00:10.347 TRACKING mode=HIDDEN
12:00:18.558 NAVKEY kind=TOGGLE
12:00:20.354 TRACKING mode=DASHBOARD
12:00:21.042 NAVKEY kind=SELECT
12:00:21.527 STATE 4; then 3,6
12:00:21.555 END frames=17973 layers=6016 uploads=29
Power state Asleep following last sequence.

## Verdicts
DEVICE_VERIFIED: native session state transitions and tracking recovery after wake and Home Space return, calibration, dashboard state/idle hide, physical pinch HIDDEN->DASHBOARD and ACTIVE->ACTIVE, keyboard menu transition, ControlsActivity launch/return, native session end on sleep.
PARTIAL: actual HUD optical display/readability pending wearer confirmation. Memo navigation reached ACTIVE via initial feature order NOTIFICATIONS,MEMO,TELEPROMPTER; feature ID not logged and content not verified. No edits to saved memo.
NOT_TESTED: teleprompter navigation/scroll; attempted navigation aborted at expected MENU check when Puck entered Asleep. Not a demonstrated feature failure. Korean/English speech and audibility; UI hierarchy stream unavailable in two attempts, no private screen contents retained. No blind taps or permission bypass.
BLOCKED: all new M3 media/realtime functionality; phone absent in ADB.
Frame/layer/upload counters are cumulative diagnostic counters only, not measured dropped frames, FPS or rendering latency.
No private memo, credentials, images, voice or notification contents stored. No developer worktree edits. No APK swap. No main merge.

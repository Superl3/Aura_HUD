# S7 long-duration checkpoint — BLOCKED by candidate replacement
Date: 2026-12-05 KST
Expected source SHA e1040eacee5c07b743093935f45c59c082251ad7
Expected local M3 APK SHA256 2505ddc0134fdfc1f1887b69f18d040923ae1880cc1277581ad6ec378800f8dc
Initial inspection: identified Puck-A, Android API34, 100% battery, AC powered, 36.0 C, thermal status 2, data free approximately 148 GB. Initial APK hash matched M3.
During repeated setup the ControlsActivity lost foreground to XR SysUiVisibilityBarrier / BoundarySetupActivity, and focus/scroll position changed. Standard app launch and keyboard navigation attempted; one controlled app restart without active capture and without clearing data. No recording consent activated for the 5-minute trial.
S7-VideoDurationTrial.ps1 saved in S7 evidence directory. Candidate SHA preflight rejected the run before activating recording. Independent device inspection confirmed installed version 0.4.0-n-candidate, SHA256 948f3000c65eff705916048e8cbc10bcf333cef3779bef67330e84984516dda2, last update 2026-12-05 16:26:58. Exact N source provenance not established in this trial. Device occupancy collision suspected; identity of installer not independently verified.
No active MediaCaptureService on final inspection. Previous completed 10.365189s recording and prior orphan partial remained at preceding storage check. No deletion, replacement installation, microphone activation, external transmission, or developer worktree changes in this trial.
Verdict: 5min and 30min BLOCKED (candidate/occupancy changed), HUD-hidden capture and A/V NOT_TESTED. Existing M3 smoke test DEVICE_VERIFIED remains valid for its exact APK only. Do not generalize that result to N.
Require exclusive device reservation and exact candidate source/artifact agreement before the next capture test. Do not overwrite the installed N candidate while another trial may be underway. Charging state means battery-drain measurement would not be valid.

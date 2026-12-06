# S7 evidence archive

Historical reports from prior device and low-impact sessions, not new tests on the R2 snapshot. Exact source/APK/profile in each report scopes the observation. Later results may supersede older HOLDs. Historical Windows paths are provenance only; the relevant reports, metadata and synthetic replay are now in this repo.

| Report | Evidence |
|---|---|
| [Baseline](S7-BASELINE-CHECKPOINT.md) | S6 identity, permission revoke, cold launch, unauthenticated shell HTTPS |
| [Wearer](S7-WEARER-TRIAL-01.md) | S6 tracking, navigation and user observations |
| [M3 checkpoint](S7-M3-DEVICE-CHECKPOINT-01.md) | M3 exact identity, permission/consent, XR layer counters, phone UI |
| [M3 recording](S7-M3-REAL-CAMERA-SMOKE-01.md) | Actual 1080p30 camera-only capture and decode, keyboard stop; abnormal partial-file/touch caveat |
| [Duration hold](S7-M3-LONG-DURATION-HOLD-01.md) | Interrupted long trial due to changed candidate, not duration success/failure |
| [Queue resume](S7-QUEUE-RESUME-01.md) | N9 installed provenance, permissions, preserved file, no new capture |
| [Low-impact N9](S7-LOW-IMPACT-N9-01.md) | Synthetic Gateway 8/8, native pass, retained MP4 rehash/decode, merge preview |

[Low-impact metadata](low-impact-n9-01/) includes exact source, normalized test logs and probe metrics. Replay source and synthetic JPEG are under tools/audit/s7. Raw private media, device identifiers in the obsolete duration script, credentials, machine-specific full logs and binaries are excluded. Product UI historical build02: BUILD SUCCESSFUL in 30s, 206 actionable tasks (18 executed, 188 up-to-date); exact b46ac0a push 47504710777 and PR 47506366511 SUCCESS. Not proof of merged N10+UI build.

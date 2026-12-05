# R4 focused Puck diagnostic — R4-01 / R3-03

Date: 2026-12-06 KST
Source: 6ca1f5d20e5a03a3d2efc33a10cc261bc775484e
Reviewed predecessor: 62de850305968fb2724d418f9f3554f5bdd29ca8 (R4 report 38eaec9d439c9160478e708d056da9507e047783).
Standalone hardware-debug-androidTest.apk: 47,856,953 bytes; SHA256 efac430060cb71b5903f82d954ddc54d5b65dd6a9e5924a6440acc8271a94b3e.
Public cert SHA256 dee8e80a12db624063c399a96536bfde366ec0211c51d824479f480e2f38d678.
Target: axrpuck Android XR Puck API34. Self-target package io.github.superl3.aurahud.hardware.test; runner io.github.superl3.aurahud.hardware.R2MediaInstrumentation. Manifest inspected, no CAMERA, RECORD_AUDIO or INTERNET. Existing diagnostic update only, Android package manager install -r SUCCESS (no uninstall/downgrade/data clear). Production capture services reported none at preflight. Shubi dedicated queue task AuraHUD-R4-acceptance, install job complete before instrument job. Instrument job completed in 13,927 ms, exit0. Queue step output was truncated, so retrieved complete retained process output (17 lines, no eviction, outputTruncated=false) rather than re-running or treating exit0 as PASS.

[Actual runner output](r4-01-01/runner.txt). All five files match expected accepted/declared/extractor/decoder sample counts (AVC75/AAC23). Exact previous fixture SHA matched. Negative incorrect known-span, truncated container and exact R4-01 corrupted terminal stsz entry all rejected on actual Android. EGL and hardware AVC/AAC, muxer/actual extractor and full decoder EOS tested. Prefix camera/mic acknowledgement flags simulated, not HAL fault injection. Synthetic temp cleanup PASS before finish, terminal PASS. No actual camera/microphone, provider/network, user scene, XR optics, or production installation. The old failed R3-03 snapshot is historical; original R3-03 retest and R4 review remain unchanged.

Later read-only package-check groups for both Puck and phone were rejected stale (started=false) by Shubi managed revision check. No follow-on installation; shared-device scenario may have changed. One attempted installed APK pull was rejected UNSUPPORTED_ADB_STEP; did not circumvent with raw ADB. Production installed cert/version not reconfirmed. Diagnostic package deliberately remains installed (previously existed; no removal requested).

Disposition: DEVICE_VERIFIED for this standalone synthetic diagnostic scope; R4-01 source + exact mutation negative/normal cases accepted. Does not prove all MP4 payloads decode or real capture/ownership/FGS paths. Stage0 complete on this source. Do not repeat unless relevant source changes or a specific evidence gap exists.

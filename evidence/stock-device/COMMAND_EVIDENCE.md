# Evidence and reproducibility
S1 commands executed via selected Puck ADB transport (host address and device identifiers omitted):
getprop; pm list features; pm list packages -s; service list; dumpsys -l; dumpsys sensorservice; dumpsys display; dumpsys media.camera; dumpsys audio; dumpsys input; dumpsys location; dumpsys bluetooth_manager; dumpsys wifi; dumpsys speech_recognition (empty); getevent -lp; dumpsys SurfaceFlinger; cmd package query-services --brief -a android.speech.RecognitionService; pm list permissions -f (NPE); pm list permissions; dumpsys media.audio_policy; dumpsys cpm; dumpsys package android.
S3: javac, d8 --min-api 34, aapt2 link, jar, zipalign, keytool, apksigner sign/verify all succeeded. Hash confirmed via certutil after Get-FileHash unavailable.
adb install: Success. adb shell am start -W -n com.aurahud.stockdiagnostic/.MainActivity: Status ok, COLD, TotalTime=408 ms.
Selected activity evidence: xrDesktopMode=full-space-managed; ResumedActivity com.aurahud.stockdiagnostic/.MainActivity.
App-only log filtered to known diagnostic lines; no full dumpsys, device identifiers, account info, location coordinates, camera frames, audio samples, signing keys or raw logs included.
Source and manifest included for review. Debug build is local only; this record predates evidence PR/CI and does not assert a repository CI build of the diagnostic.
Interactive S3 retest: app-only diagnostic logcat and targeted dumpsys package permission checks; ActivityManager topResumedActivity still full-space-managed. See diagnostic/app-interaction-evidence.txt. Local Android SDK javap confirmed routeType=15 is TYPE_BUILTIN_MIC. No sensitive media or identifiers included.

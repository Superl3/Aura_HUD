# Separate X capability probe

This is NOT part of the production Gradle project. Build the normal Puck APK first, then
use Gradle 9.6.0/JDK17/SDK36 (same pins) from this directory:

    gradle --offline --no-daemon -PsourceApk=/absolute/path/to/app-debug.apk assembleDebug

The diagnostic APK is build/outputs/apk/debug/AuraHUD-X-Probe-debug.apk (verify the
actual filename). It stages the exact libaurahud_native.so from that source APK, and uses
the pinned loader AAR. Verify SHA-256 of both native libraries in source and probe APKs.
No camera/audio/network permissions, no production manifest changes, no raw joint logging.

Only run on a reserved, stationary Puck. Let any previous XR session stop normally;
do not force-stop another session's work, run concurrent XR sessions or replace its app.
Install this distinct package without -g. Default launch inventories extensions, limits,
spaces, formats and core action symbols, with no visible layer or tracking:

    adb -s SERIAL install -r PATH_TO_PROBE_APK
    adb -s SERIAL shell am start -n com.aurahud.stockx/.ProbeActivity
    adb -s SERIAL logcat -d -s AuraHudNative:I AuraHudXProbe:I

Use a fresh timestamp/PID filter instead of clearing global logs. An awake interactive
trial can explicitly request the synthetic quad and user-granted tracking:

    adb -s SERIAL shell am start -n com.aurahud.stockx/.ProbeActivity --ez show true --ez tracking true

If either tracking permission is missing, the probe redirects to a separate ordinary
Home Space PermissionActivity and exits without creating an XR session. It can also
be launched directly:

    adb -s SERIAL shell am start -n com.aurahud.stockx/.PermissionActivity

Allow head and hand individually in the system dialogs, then tap Start 25-second
joint test. App permission settings are available if a dialog is unavailable.
No automatic permission grant, no XR worker while a permission prompt is pending.
The border disappears after 12 s and the worker requests exit after 25 s. Capture
TRACK_END, XR_PERF, END, actual visibility and normal teardown separately. An asleep
trial may not reach READY; capability enumeration then does not imply frame success.
The probe is not a GPU profiler, no camera/AI co-load test, and does not establish
support for an optional extension simply by its enumeration.

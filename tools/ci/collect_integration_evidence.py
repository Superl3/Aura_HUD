"""Collect build outputs, never runtime payloads. Run after the default debug CI build."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import xml.etree.ElementTree as ET
import zipfile


ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "ci-output"
OUT.mkdir(exist_ok=True)
ANDROID = "{http://schemas.android.com/apk/res/android}"


def artifact(module, name):
    apk = ROOT / module / "build/outputs/apk/debug" / name
    if module == "app":
        # Exact transformed SingleArtifact.MERGED_MANIFEST used for packaging.
        manifest = ROOT / module / "build/outputs/aurahud/debug/AndroidManifest.xml"
    else:
        manifests = sorted((ROOT / module / "build/intermediates/merged_manifests").rglob("AndroidManifest.xml"))
        if len(manifests) != 1:
            raise RuntimeError(f"Expected one merged debug manifest for {module}: {len(manifests)}")
        manifest = manifests[0]
    shutil.copyfile(manifest, OUT / f"{module}-merged-manifest.xml")
    xml = ET.parse(manifest).getroot()
    sdk = xml.find("uses-sdk")
    app = xml.find("application")
    with zipfile.ZipFile(apk) as archive:
        native = sorted(n for n in archive.namelist() if n.startswith("lib/") and n.endswith(".so"))
    activities = [{"name": e.get(ANDROID + "name"), "exported": e.get(ANDROID + "exported"),
                   "properties": [{"name": p.get(ANDROID + "name"), "value": p.get(ANDROID + "value")}
                                  for p in e.findall("property")]} for e in app.findall("activity")]
    services = [{"name": e.get(ANDROID + "name"), "exported": e.get(ANDROID + "exported"),
                 "permission": e.get(ANDROID + "permission"),
                 "foreground_service_type": e.get(ANDROID + "foregroundServiceType"), "process": e.get(ANDROID + "process")}
                for e in app.findall("service")]
    native_declarations = [{"name": e.get(ANDROID + "name"), "required": e.get(ANDROID + "required")}
                           for e in app.findall("uses-native-library")]
    queries = xml.find("queries")
    query_actions = [e.get(ANDROID + "name") for e in queries.findall("intent/action")] if queries is not None else []
    query_providers = [e.get(ANDROID + "authorities") for e in queries.findall("provider")] if queries is not None else []
    return {
        "activities": activities,
        "services": services,
        "native_declarations": native_declarations,
        "query_actions": query_actions,
        "query_providers": query_providers,
        "path": str(apk.relative_to(ROOT)),
        "sha256": hashlib.sha256(apk.read_bytes()).hexdigest(),
        "bytes": apk.stat().st_size,
        "package": xml.get("package"),
        "minSdk": sdk.get(ANDROID + "minSdkVersion") if sdk is not None else None,
        "targetSdk": sdk.get(ANDROID + "targetSdkVersion") if sdk is not None else None,
        "permissions": sorted(e.get(ANDROID + "name") for e in xml.findall("uses-permission")),
        "features": [{"name": e.get(ANDROID + "name"), "required": e.get(ANDROID + "required")} for e in xml.findall("uses-feature")],
        "properties": [{"name": e.get(ANDROID + "name"), "value": e.get(ANDROID + "value")} for e in app.findall("property")],
        "native_libraries": native,
    }


suites = []
for path in sorted(ROOT.glob("*/build/test-results/testDebugUnitTest/TEST-*.xml")):
    xml = ET.parse(path).getroot()
    suites.append({"module": path.relative_to(ROOT).parts[0], "suite": xml.get("name"),
                   **{key: int(xml.get(key, "0")) for key in ("tests", "failures", "errors", "skipped")}})
if not suites:
    raise RuntimeError("No unit-test XML found")
evidence = {
    "source_sha": subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
    "run_id": os.environ.get("GITHUB_RUN_ID"),
    "event": os.environ.get("GITHUB_EVENT_NAME"),
    "scope": "Build and unit-test evidence only; Native launcher configured; live integration and device gates remain.",
    "tests": suites,
    "totals": {key: sum(s[key] for s in suites) for key in ("tests", "failures", "errors", "skipped")},
    "apks": [artifact("app", "app-debug.apk"), artifact("phone-companion", "phone-companion-debug.apk")],
}
# Retain diagnostic evidence even if a gate fails.
(OUT / "integration-evidence.json").write_text(json.dumps(evidence, indent=2) + "\n", encoding="utf-8")
print("AURAHUD_BUILD_EVIDENCE " + json.dumps(evidence, sort_keys=True))
# Check the actual merged output, not just the source manifest.
puck, phone = evidence["apks"]
start_mode = "android.window.PROPERTY_XR_ACTIVITY_START_MODE"
by_name = {a["name"].rsplit(".", 1)[-1]: a for a in puck["activities"]}
def verify(condition, reason):
    if not condition:
        raise RuntimeError(reason)
verify(puck["package"] == "io.github.superl3.aurahud" and puck["minSdk"] == "34" and puck["targetSdk"] == "36",
       "Puck package/SDK drift")
verify(phone["package"] == "io.github.superl3.aurahud.phone" and phone["minSdk"] == "28" and phone["targetSdk"] == "36",
       "Phone package/SDK drift")
verify(not any(p["name"] == start_mode for p in puck["properties"]), "Conflicting application XR start mode")
for name, mode, exported in [
    ("MainActivity", "FULL_SPACE_UNMANAGED", "true"),
    ("ManagedHudActivity", "FULL_SPACE_MANAGED", "false"),
    ("ControlsActivity", "HOME_SPACE", "false"),
    ("NConnectionActivity", "HOME_SPACE", "false"),
]:
    a = by_name.get(name)
    verify(a is not None and a["exported"] == exported and
           any(p["name"] == start_mode and p["value"] == "XR_ACTIVITY_START_MODE_" + mode for p in a["properties"]),
           "Wrong XR entry: " + name)
verify([n for n in puck["native_declarations"] if n["name"] == "libopenxr.google.so"] ==
       [{"name": "libopenxr.google.so", "required": "false"}], "Expected one optional OpenXR native library")
verify("lib/arm64-v8a/libaurahud_native.so" in puck["native_libraries"], "Missing arm64 Native HUD")
verify("android.speech.RecognitionService" in puck["query_actions"], "Missing speech query")
verify(set("android.permission." + p for p in ["HEAD_TRACKING", "HAND_TRACKING", "RECORD_AUDIO", "CAMERA",
                                             "INTERNET", "ACCESS_NETWORK_STATE"]).issubset(puck["permissions"]),
       "Missing reviewed permission declaration")
verify(any(s["module"] == "app" and s["tests"] > 0 for s in suites), "Missing app composition tests")

puck_services = {s["name"].rsplit(".", 1)[-1]: s for s in puck["services"]}
capture = puck_services.get("MediaCaptureService", {})
verify(capture.get("exported") == "false" and
       set(capture.get("foreground_service_type", "").split("|")) == {"camera", "microphone"},
       "Capture service must be nonexported, camera/microphone typed")
verify(set("android.permission." + p for p in [
    "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_CAMERA", "FOREGROUND_SERVICE_MICROPHONE",
    "POST_NOTIFICATIONS", "MODIFY_AUDIO_SETTINGS", "WRITE_SETTINGS"
]).issubset(puck["permissions"]), "Missing capture or reviewed V2 permission")
verify(not any(s.get("permission") == "android.permission.BIND_ACCESSIBILITY_SERVICE"
               for s in puck["services"]), "E4 must not be silently installed")
verify(all(evidence["totals"][k] == 0 for k in ("failures", "errors", "skipped")),
       "Unit test failures/errors/skips")
phone_services = {s["name"].rsplit(".", 1)[-1]: s for s in phone["services"]}
verify(phone_services.get("RelayService", {}).get("foreground_service_type") == "connectedDevice" and
       phone_services.get("RelayService", {}).get("exported") == "false", "Phone relay manifest drift")
verify(phone_services.get("RelayListener", {}).get("permission") == "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
       "Phone notification listener permission drift")
vpn = puck_services.get("PuckVpnService", {})
verify(vpn.get("permission") == "android.permission.BIND_VPN_SERVICE" and vpn.get("process") == ":n_vpn" and
       vpn.get("foreground_service_type") == "specialUse", "VPN must be Android-authorized and process isolated")
verify("BridgeService" not in puck_services and "PuckVpnService" not in phone_services,
       "Wrong role service packaged")
verify(phone_services.get("BridgeService", {}).get("exported") == "false" and
       phone_services.get("BridgeService", {}).get("foreground_service_type") == "connectedDevice", "Phone group service drift")
verify("lib/arm64-v8a/libhev-socks5-tunnel.so" in puck["native_libraries"], "Missing HEV engine in Puck")
verify(not any("libhev-socks5-tunnel.so" in x for x in phone["native_libraries"]), "VPN native engine should not be in phone")
with zipfile.ZipFile(ROOT / "app/build/outputs/apk/debug/app-debug.apk") as archive:
    verify(archive.read("assets/native-licenses/hev-commit.txt").decode().strip() == "0a05221275a51a884d93328c55fc2fbc9e9b6974", "HEV pin mismatch")
    verify("assets/native-licenses/LICENSE" in archive.namelist(), "Missing HEV license")
verify(sum(s["tests"] for s in suites if s["module"] == "wireless-bridge") >= 13, "Missing N bridge tests")
print("AURAHUD_MANIFEST_GATES PASS")

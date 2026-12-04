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
    return {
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
    "scope": "Build and unit-test evidence only; default Puck launcher remains MOCK; no device validation.",
    "tests": suites,
    "totals": {key: sum(s[key] for s in suites) for key in ("tests", "failures", "errors", "skipped")},
    "apks": [artifact("app", "app-debug.apk"), artifact("phone-companion", "phone-companion-debug.apk")],
}
(OUT / "integration-evidence.json").write_text(json.dumps(evidence, indent=2) + "\n", encoding="utf-8")
print(json.dumps({"source_sha": evidence["source_sha"], "totals": evidence["totals"]}))

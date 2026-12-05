"""Build an isolated Android SDK-only public-package identity probe."""
from pathlib import Path
import hashlib
import os
import subprocess
import sys
import zipfile

root = Path(__file__).resolve().parent
out = Path(sys.argv[1]).resolve()
out.mkdir(parents=True, exist_ok=False)
sdk = Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk"
tools = sdk / "build-tools/36.0.0"
android = sdk / "platforms/android-36/android.jar"
java = Path(os.environ["JAVA_HOME"]) / "bin"
classes = out / "classes"
classes.mkdir()
dex = out / "dex"
dex.mkdir()
def run(*args):
    subprocess.run([str(x) for x in args], check=True)
run(java / "javac.exe", "--release", "8", "-classpath", android,
    "-d", classes, root / "IdentityProbe.java")
run(java / "jar.exe", "cf", out / "classes.jar", "-C", classes, ".")
run(tools / "d8.bat", "--lib", android, "--min-api", "28",
    "--output", dex, out / "classes.jar")
unsigned = out / "unsigned.apk"
run(tools / "aapt2.exe", "link", "-I", android, "--manifest",
    root / "AndroidManifest.xml", "-o", unsigned)
with zipfile.ZipFile(unsigned, "a", compression=zipfile.ZIP_DEFLATED) as z:
    z.write(dex / "classes.dex", "classes.dex")
aligned = out / "aligned.apk"
run(tools / "zipalign.exe", "-f", "4", unsigned, aligned)
apk = out / "S7-identity-probe.apk"
# Existing standard local Android debug key only; never create a new key.
key = Path.home() / ".android/debug.keystore"
assert key.is_file()
run(tools / "apksigner.bat", "sign", "--ks", key,
    "--ks-key-alias", "androiddebugkey", "--ks-pass", "pass:android",
    "--key-pass", "pass:android", "--out", apk, aligned)
cert = subprocess.check_output([str(tools / "apksigner.bat"), "verify",
    "--print-certs", str(apk)], text=True)
assert "dee8e80a12db624063c399a96536bfde366ec0211c51d824479f480e2f38d678" in cert
manifest = subprocess.check_output([str(tools / "aapt2.exe"), "dump", "xmltree",
    "--file", "AndroidManifest.xml", str(apk)], text=True)
assert "uses-permission" not in manifest
assert "io.github.superl3.aurahud.s7.probe" in manifest
(out / "cert.txt").write_text(cert, encoding="utf-8")
(out / "manifest.txt").write_text(manifest, encoding="utf-8")
print("PROBE_BUILT", apk, apk.stat().st_size, hashlib.sha256(apk.read_bytes()).hexdigest())

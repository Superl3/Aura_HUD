"""R2-031: clean, pinned HEV build and fail-closed packaging verification.

Only the explicit build command produces provenance. The verifier never
regenerates the receipt or blesses arbitrary preexisting libraries.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import struct
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[2]
PIN = "0a05221275a51a884d93328c55fc2fbc9e9b6974"
NDK = "29.0.14206865"
ABIS = {"arm64-v8a": (2, 183), "armeabi-v7a": (1, 40), "x86_64": (2, 62)}
LIB = "libhev-socks5-tunnel.so"
INPUTS = ("wireless-bridge/native/build.sh", "wireless-bridge/native/Application.mk",
          "wireless-bridge/native/puck-jni.c")


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def git(src, *args):
    return subprocess.check_output(["git", "-C", str(src), *args], text=True).strip()


def generated(root):
    return root / "wireless-bridge/build/generated/hev"


def receipt(root):
    return generated(root) / "assets/native-licenses/r2-hev-provenance.json"


def source_inputs(root):
    return {path: sha(root / path) for path in INPUTS}


def verify_elf(data, abi):
    elf_class, machine = ABIS[abi]
    require(len(data) > 64 and data[:4] == b"\x7fELF" and data[4] == elf_class
            and data[5] == 1 and struct.unpack_from("<H", data, 16)[0] == 3
            and struct.unpack_from("<H", data, 18)[0] == machine,
            "Invalid HEV shared ELF for " + abi)


def artifacts(root):
    out = generated(root)
    libs = out / "jniLibs"
    expected = {f"jniLibs/{abi}/{LIB}" for abi in ABIS}
    actual = {p.relative_to(out).as_posix() for p in libs.rglob("*.so") if p.is_file()}
    require(actual == expected, f"Missing/unexpected HEV native files: {sorted(actual ^ expected)}")
    paths = {}
    for abi in ABIS:
        p = libs / abi / LIB
        verify_elf(p.read_bytes(), abi)
        paths[p.relative_to(out).as_posix()] = sha(p)
    licenses = out / "assets/native-licenses"
    require((licenses / "LICENSE").is_file() and (licenses / "LICENSE").stat().st_size > 0,
            "Missing HEV upstream license")
    require((licenses / "hev-commit.txt").read_text().strip() == PIN, "Wrong HEV upstream pin")
    for p in licenses.iterdir():
        if p.is_file() and p.name != receipt(root).name:
            require(p.stat().st_size > 0, "Empty native license: " + p.name)
            paths[p.relative_to(out).as_posix()] = sha(p)
    return paths


def verify(root):
    record = json.loads(receipt(root).read_text(encoding="utf-8"))
    require(record.get("format") == 1 and record.get("upstream") == PIN and
            record.get("ndk") == NDK, "Wrong HEV provenance version/pin/NDK")
    require(record.get("inputs") == source_inputs(root), "Stale HEV build inputs")
    require(record.get("outputs") == artifacts(root), "Stale or modified HEV binaries/licenses")
    submodules = record.get("submodules")
    require(isinstance(submodules, list) and submodules and
            all(isinstance(s, str) and s.startswith(" ") for s in submodules),
            "Missing pinned HEV submodule provenance")
    return record


def build(root):
    require(os.name == "posix", "HEV clean build requires Linux + pinned Android NDK")
    sdk = Path(os.environ.get("ANDROID_SDK_ROOT") or os.environ["ANDROID_HOME"])
    ndk = sdk / "ndk" / NDK
    require((ndk / "ndk-build").is_file(), "Missing pinned NDK " + NDK)
    require("Pkg.Revision = " + NDK in (ndk / "source.properties").read_text(),
            "NDK revision mismatch")
    base = root / "wireless-bridge/build"
    # Remove only our module's generated build outputs; no other worktree or SDK.
    for relative in ("native-src", "native-obj", "generated/hev"):
        path = base / relative
        require(not path.is_symlink(), "Refusing symlink build directory")
        if path.exists():
            shutil.rmtree(path)
    subprocess.run(["bash", str(root / INPUTS[0])], cwd=root, check=True)
    src = base / "native-src"
    require(git(src, "rev-parse", "HEAD") == PIN, "Unexpected HEV checkout")
    require(sha(src / "src/hev-jni.c") == sha(root / INPUTS[2]), "JNI patch mismatch")
    # git strips outer whitespace in helper; preserve the leading status marker here.
    submodules = subprocess.check_output(
        ["git", "-C", str(src), "submodule", "status", "--recursive"], text=True).splitlines()
    require(submodules and all(s.startswith(" ") for s in submodules),
            "Unpinned/uninitialized HEV submodule")
    changed = git(src, "diff", "--name-only").splitlines()
    require(set(changed) <= {"src/hev-jni.c"}, "Unexpected upstream modifications")
    record = {"format": 1, "upstream": PIN, "ndk": NDK, "submodules": submodules,
              "inputs": source_inputs(root), "outputs": artifacts(root)}
    receipt(root).write_text(json.dumps(record, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    verify(root)


def verify_apk(root, apk):
    record = verify(root)
    with zipfile.ZipFile(apk) as z:
        packaged = {n for n in z.namelist() if n.endswith("/" + LIB)}
        require(packaged == {f"lib/{abi}/{LIB}" for abi in ABIS},
                "APK HEV ABI mismatch")
        require(z.read("assets/native-licenses/" + receipt(root).name) == receipt(root).read_bytes(),
                "APK HEV receipt mismatch")
        for path, digest in record["outputs"].items():
            dest = "lib/" + path.removeprefix("jniLibs/") if path.startswith("jniLibs/") else path
            data = z.read(dest)
            if path.startswith("jniLibs/"):
                # AGP can strip symbols. Verify real ABI/type rather than assume
                # post-strip bytes equal input. App packaging opts out of stripping
                # for this pinned library, so bytes must still match.
                verify_elf(data, path.split("/")[1])
            require(hashlib.sha256(data).hexdigest() == digest, "APK native content mismatch: " + dest)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("operation", choices=["build", "verify", "verify-apk"])
    ap.add_argument("--apk", type=Path)
    args = ap.parse_args()
    if args.operation == "build":
        build(ROOT)
    elif args.operation == "verify":
        verify(ROOT)
    else:
        require(args.apk is not None, "--apk required")
        verify_apk(ROOT, args.apk)
    print("HEV_" + args.operation.upper().replace("-", "_") + " PASS")


if __name__ == "__main__":
    main()

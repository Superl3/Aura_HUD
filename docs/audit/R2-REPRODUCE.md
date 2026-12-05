# Reproduce the frozen review snapshot

Use the one review branch at the supplied exact audit head, not main or a moving feature branch. Production source merge: b57b78d6d05979287eea8c2c2a1cf7ddbabebf8d. The audit-material commit adds review documentation, evidence and host-only replay tools. No device installation is part of R2.

## Source and CI build

JDK17, Gradle9.6.0, Android SDK36, build-tools36.0.0, NDK27.0.12077973 for XR and NDK29.0.14206865 for HEV, CMake3.22.1. Versions in gradle/libs.versions.toml and CI; no wrapper. Read .github/workflows/android-ci.yml. Linux CI builds pinned HEV/submodules (0a05221275a51a884d93328c55fc2fbc9e9b6974) via wireless-bridge/native/build.sh, applies JNI adapter and packages licenses. No unproven binary substitution. N historical local build used separately verified reused native binaries; provenance in N-HANDOFF.

```sh
bash wireless-bridge/native/build.sh
gradle --no-daemon --stacktrace testDebugUnitTest :app:assembleDebug :phone-companion:assembleDebug
mkdir -p ci-output
"$ANDROID_HOME/build-tools/36.0.0/aapt2" dump xmltree --file AndroidManifest.xml app/build/outputs/apk/debug/app-debug.apk > ci-output/puck-apk-manifest.txt
python3 tools/ci/collect_integration_evidence.py
```

Dependency failure: report actual error and unexecuted checks. Default and separate opt-in natural build (-PauraM3NaturalTrial=true :app:assembleDebug) are distinct. Record artifact hashes and signer; CI debug signer may differ from local S6/M3/N.

## Host-only tests (no real keys or devices)

```sh
python3 -m venv /tmp/aura-r2-venv
/tmp/aura-r2-venv/bin/python -m pip install -r feature-assistant/gateway/requirements.txt
/tmp/aura-r2-venv/bin/python -B tools/audit/s7/replay.py
(cd hud-renderer && bash src/test/cpp/run-host-tests.sh)
```

Windows: venv Scripts/python.exe, WSL or equivalent C++17 compiler for host C++. If the checkout has CRLF, the Bash host script can fail on pipefail; compile its same test directly from hud-renderer: `g++ -std=c++17 -Wall -Wextra -Werror -pthread -Isrc/main/cpp src/test/cpp/mailbox_test.cpp -o /tmp/aura-r2-native-mailbox && /tmp/aura-r2-native-mailbox`. Gateway uses loopback fake upstream and synthetic fixtures, four original regressions plus four extra S7 cases. Extra replay source relocated from S7 isolated copy, adapting only synthetic JPEG path. No production Gateway edits. Original S7 MP4 decoded and hashed; only metadata retained in repo. Real footage/audio, personal notifications, pairing profiles, credentials, raw UI, APKs, duplicated source archives and executables are intentionally excluded. Historical CI hashes/artifact IDs retained in handoffs.

## Future S7 only (not for audit agent)

Old S7-VideoDurationTrial.ps1 omitted: hardcoded identity/transport, nested ADB scripts, force-stop fallback and obsolete M3 UI/hash. Historical results are archived. Do not run or blindly reconstruct it.

- Agree a device-scenario usage interval independently of per-command queueing. Identify exact devices, candidate/source/installed hash/signer before mutation. Use dedicated Shubi queued ADB interface when available, explicit short per-device calls; no hidden ADB loops. Do not affect other sessions.
- Confirm private-free test scene/speech/synthetic notifications. Record actual service types and activity, elapsed monotonic times, owner, thermal/battery/storage/size, stop completion. Stop only your own approved scenario. Full ffprobe/ffmpeg decode, stream timestamps, A/V drift and hash; keep metadata, not private scene bytes. Wearer checks physical FOV/readability/audio separately.
- Validate user-visible stop and consent, actual payloads, current generations and recovery. Real provider only after separate approval and operator configuration; never export credentials. No permission-presence, fake AI or loopback substitution for device acceptance.
- Report exact source/build/profile/hash and each result, see R2-STATUS and M3-FINAL.

No main merge, real device operations or external provider calls for R2.

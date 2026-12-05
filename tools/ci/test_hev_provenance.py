"""Host regressions of the actual R2 HEV gate (no native binaries fabricated for packaging)."""
import hashlib
import json
from pathlib import Path
import struct
import tempfile
import unittest
import zipfile

import hev_provenance as gate


class HevGateTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        for name in gate.INPUTS:
            p = self.root / name
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_bytes(b"pinned input fixture")
        self.out = gate.generated(self.root)
        for abi, (cls, machine) in gate.ABIS.items():
            p = self.out / "jniLibs" / abi / gate.LIB
            p.parent.mkdir(parents=True, exist_ok=True)
            elf = bytearray(128)
            elf[:6] = b"\x7fELF" + bytes([cls, 1])
            struct.pack_into("<HH", elf, 16, 3, machine)
            p.write_bytes(elf)
        licenses = self.out / "assets/native-licenses"
        licenses.mkdir(parents=True)
        (licenses / "LICENSE").write_text("license fixture")
        (licenses / "hev-commit.txt").write_text(gate.PIN)
        self.record = {"format": 1, "upstream": gate.PIN, "ndk": gate.NDK,
                       "submodules": [" " + "a" * 40 + " fixture"],
                       "inputs": gate.source_inputs(self.root), "outputs": gate.artifacts(self.root)}
        gate.receipt(self.root).write_text(json.dumps(self.record))
        self.lib = self.out / "jniLibs/arm64-v8a" / gate.LIB

    def tearDown(self):
        self.tmp.cleanup()

    def test_missing_receipt_or_library_rejected(self):
        self.lib.unlink()
        with self.assertRaisesRegex(RuntimeError, "native files"):
            gate.verify(self.root)
        gate.receipt(self.root).unlink()
        with self.assertRaises(FileNotFoundError):
            gate.verify(self.root)

    def test_stale_inputs_and_modified_outputs_rejected(self):
        p = self.root / gate.INPUTS[2]
        original = p.read_bytes()
        p.write_bytes(b"changed")
        with self.assertRaisesRegex(RuntimeError, "Stale HEV build inputs"):
            gate.verify(self.root)
        p.write_bytes(original)
        self.lib.write_bytes(self.lib.read_bytes() + b"extra")
        with self.assertRaisesRegex(RuntimeError, "modified HEV"):
            gate.verify(self.root)

    def test_wrong_architecture_rejected(self):
        self.lib.write_bytes((self.out / "jniLibs/x86_64" / gate.LIB).read_bytes())
        with self.assertRaisesRegex(RuntimeError, "Invalid HEV shared ELF"):
            gate.verify(self.root)

    def test_license_missing_rejected(self):
        (self.out / "assets/native-licenses/LICENSE").unlink()
        with self.assertRaisesRegex(RuntimeError, "Missing HEV upstream license"):
            gate.verify(self.root)

    def test_actual_zip_contents_verified(self):
        gate.verify(self.root)
        apk = self.root / "fixture.apk"
        def make_apk(tamper=False):
            with zipfile.ZipFile(apk, "w") as z:
                z.write(gate.receipt(self.root), "assets/native-licenses/" + gate.receipt(self.root).name)
                for path in self.record["outputs"]:
                    dest = "lib/" + path.removeprefix("jniLibs/") if path.startswith("jniLibs/") else path
                    data = (self.out / path).read_bytes()
                    if tamper and path.endswith("LICENSE"):
                        data += b"modified"
                    z.writestr(dest, data)
        make_apk()
        gate.verify_apk(self.root, apk)
        make_apk(True)
        with self.assertRaisesRegex(RuntimeError, "APK native content mismatch"):
            gate.verify_apk(self.root, apk)


if __name__ == "__main__":
    unittest.main()

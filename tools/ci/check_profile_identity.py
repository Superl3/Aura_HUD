"""Verify actual APK identity from aapt2 dump badging (default, phone, trial)."""
import re
import sys
from pathlib import Path

def identity(path):
    first = Path(path).read_text(encoding="utf-8").splitlines()[0]
    match = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", first)
    if not match:
        raise ValueError("Missing package/version identity: " + path)
    package, code, name = match.groups()
    return package, int(code), name

puck, phone, trial = map(identity, sys.argv[1:])
assert puck[0] == trial[0] == "io.github.superl3.aurahud"
assert phone[0] == "io.github.superl3.aurahud.phone"
assert puck[1] == phone[1] and trial[1] > puck[1]
assert "natural-trial" not in puck[2] and "natural-trial" in trial[2]
print("Default, companion and natural-trial package/version identities PASS", puck, phone, trial)

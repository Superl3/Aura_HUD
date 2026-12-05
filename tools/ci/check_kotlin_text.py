"""Reject lossy source decoding and the known R3-05 mojibake pattern."""
from pathlib import Path
import re
import subprocess

root = Path(__file__).resolve().parents[2]
files = subprocess.check_output(
    ["git", "-C", str(root), "ls-files", "-z", "*.kt"]
).decode("utf-8").split("\0")
bad = []
for name in filter(None, files):
    path = root / name
    try:
        source = path.read_text(encoding="utf-8")
    except UnicodeError:
        bad.append(name + ": invalid UTF-8")
        continue
    for number, line in enumerate(source.splitlines(), 1):
        if re.search(r'"\?{2,}', line) or "\ufffd" in line:
            bad.append(f"{name}:{number}: probable lossy text")
panel = root / "app/src/main/kotlin/io/github/superl3/aurahud/M3ControlsPanel.kt"
expected = '단일 녹화 최대 30분 / 샘플 데이터 3GiB. 자동 분할 없음.'
if expected not in panel.read_text(encoding="utf-8"):
    bad.append("Missing exact Korean recording disclosure")
if bad:
    raise SystemExit("\n".join(bad))
print("Kotlin UTF-8 and lossy-string scan PASS")

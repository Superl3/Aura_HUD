"""Host-only S7 replay: synthetic data and loopback fake provider."""
import sys
import unittest
from pathlib import Path

root = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(root / "feature-assistant" / "gateway"))
sys.path.insert(0, str(Path(__file__).resolve().parent))

if __name__ == "__main__":
    suite = unittest.defaultTestLoader.loadTestsFromNames(
        ["test_gateway", "test_s7_low_impact"]
    )
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    raise SystemExit(0 if result.wasSuccessful() else 1)

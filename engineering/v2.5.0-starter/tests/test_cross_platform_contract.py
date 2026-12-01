import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "example" / "lantouchpad"


class CrossPlatformContractTests(unittest.TestCase):
    def test_android_touch_frame_fields_match_windows_validator(self):
        kotlin = (ANDROID / "TouchFrameProtocol.kt").read_text(encoding="utf-8")
        python = (ROOT / "windows" / "protocol_v3.py").read_text(encoding="utf-8")
        for field in ("type", "display", "seq", "event_time_ms", "contacts", "id", "phase", "x", "y", "pressure", "orientation_deg", "primary"):
            self.assertIn(f'"{field}"', kotlin)
            self.assertIn(f'"{field}"', python)
        self.assertIn('"touch_frame"', kotlin)
        self.assertIn('"touch_cancel"', kotlin)

    def test_android_and_windows_resume_manifests_use_same_chunk_contract(self):
        kotlin = (ANDROID / "ResumableTransferLedger.kt").read_text(encoding="utf-8")
        python = (ROOT / "windows" / "resume_store.py").read_text(encoding="utf-8")
        for field in ("schema", "size", "sha256", "chunk_size", "received_bits"):
            self.assertIn(f'"{field}"', kotlin)
            self.assertIn(f'"{field}"', python)

    def test_normalized_viewport_coordinates_are_converted_once_on_windows(self):
        kotlin = (ANDROID / "AdaptiveViewport.kt").read_text(encoding="utf-8")
        python = (ROOT / "windows" / "protocol_v3.py").read_text(encoding="utf-8")
        self.assertIn("mapToNormalized", kotlin)
        self.assertIn("to_physical_contacts", python)
        self.assertIn('"left"', python)
        self.assertIn('"top"', python)


if __name__ == "__main__":
    unittest.main()

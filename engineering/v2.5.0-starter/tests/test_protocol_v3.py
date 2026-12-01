import unittest

from windows.protocol_v3 import to_physical_contacts, validate_touch_frame


class ProtocolV3Tests(unittest.TestCase):
    def test_valid_multi_touch_frame(self):
        payload = {"type": "touch_frame", "seq": 1, "display": 2, "event_time_ms": 100, "contacts": [
            {"id": 4, "phase": "down", "x": 0.2, "y": 0.4, "pressure": 0.7, "orientation_deg": 0, "primary": True},
            {"id": 9, "phase": "move", "x": 0.8, "y": 0.5, "pressure": 0.5, "orientation_deg": 90, "primary": False},
        ]}
        contacts = validate_touch_frame(payload)
        self.assertEqual(len(contacts), 2)

    def test_rejects_duplicate_pointer_ids(self):
        payload = {"type": "touch_frame", "seq": 1, "display": 1, "event_time_ms": 100, "contacts": [
            {"id": 1, "phase": "down", "x": 0.2, "y": 0.4, "primary": True},
            {"id": 1, "phase": "move", "x": 0.3, "y": 0.5, "primary": True},
        ]}
        with self.assertRaises(ValueError):
            validate_touch_frame(payload)

    def test_negative_monitor_origin_is_preserved(self):
        contact = [{"id": 1, "phase": "down", "x": 0.5, "y": 0.5, "pressure": 0.5, "orientation": 0, "primary": True}]
        mapped = to_physical_contacts(contact, {"left": -1920, "top": -200, "width": 1920, "height": 1080})
        self.assertLess(mapped[0]["x"], 0)
        self.assertEqual(mapped[0]["x"], -960)


if __name__ == "__main__":
    unittest.main()

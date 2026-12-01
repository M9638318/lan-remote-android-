from __future__ import annotations

import unittest

from windows import remote_features


class FakeSession:
    pass


class RemoteFeatureTests(unittest.TestCase):
    def test_lock_after_session_is_stored_without_locking_immediately(self):
        session = FakeSession()
        result = remote_features.apply_remote_setting(
            session, {"key": "lock_after_session", "enabled": True}
        )
        self.assertTrue(result["supported"])
        self.assertTrue(session.lock_after_session)

    def test_restore_audio_preference_is_stored(self):
        session = FakeSession()
        result = remote_features.apply_remote_setting(
            session, {"key": "restore_audio", "enabled": False}
        )
        self.assertTrue(result["supported"])
        self.assertFalse(session.restore_audio)

    def test_unimplemented_secure_features_are_reported_as_unavailable(self):
        session = FakeSession()
        for key in ("auto_unlock", "fingerprint", "key_mapping", "tablet_touch", "clipboard_sync"):
            with self.subTest(key=key):
                result = remote_features.apply_remote_setting(
                    session, {"key": key, "enabled": True}
                )
                self.assertFalse(result["supported"])
                self.assertIn("尚未接入", result["message"])


    def test_mute_host_captures_and_restores_original_audio_state(self):
        original_read = remote_features._read_audio_state
        original_write = remote_features._write_audio_state
        writes = []
        remote_features._read_audio_state = lambda: (False, 0.62)
        remote_features._write_audio_state = lambda muted, volume: writes.append((muted, volume))
        try:
            session = FakeSession()
            enabled = remote_features.apply_remote_setting(
                session, {"key": "mute_host", "enabled": True}
            )
            self.assertTrue(enabled["supported"])
            self.assertEqual(writes[-1], (True, 0.62))
            disabled = remote_features.apply_remote_setting(
                session, {"key": "mute_host", "enabled": False}
            )
            self.assertTrue(disabled["supported"])
            self.assertEqual(writes[-1], (False, 0.62))
            self.assertIsNone(session.audio_snapshot)
        finally:
            remote_features._read_audio_state = original_read
            remote_features._write_audio_state = original_write

    def test_privacy_screen_can_be_enabled_and_restored(self):
        original = remote_features._set_display_power
        calls = []
        remote_features._set_display_power = lambda power_on: calls.append(power_on)
        try:
            session = FakeSession()
            enabled = remote_features.apply_remote_setting(
                session, {"key": "privacy_screen", "enabled": True}
            )
            self.assertTrue(enabled["supported"])
            self.assertTrue(session.privacy_screen_enabled)
            disabled = remote_features.apply_remote_setting(
                session, {"key": "privacy_screen", "enabled": False}
            )
            self.assertTrue(disabled["supported"])
            self.assertFalse(session.privacy_screen_enabled)
            self.assertEqual(calls, [False, True])
        finally:
            remote_features._set_display_power = original

    def test_disconnect_cleanup_restores_temporary_display_and_audio_state(self):
        originals = (
            remote_features._set_display_power,
            remote_features._write_audio_state,
            remote_features._lock_workstation,
        )
        calls = []
        remote_features._set_display_power = lambda power_on: calls.append(("display", power_on))
        remote_features._write_audio_state = lambda muted, volume: calls.append(("audio", muted, volume))
        remote_features._lock_workstation = lambda: calls.append(("lock",))
        try:
            session = FakeSession()
            session.privacy_screen_enabled = True
            session.audio_snapshot = (False, 0.45)
            session.restore_audio = True
            session.lock_after_session = True
            remote_features.cleanup_remote_settings(session)
            self.assertIn(("display", True), calls)
            self.assertIn(("audio", False, 0.45), calls)
            self.assertIn(("lock",), calls)
            self.assertFalse(session.privacy_screen_enabled)
            self.assertIsNone(session.audio_snapshot)
        finally:
            remote_features._set_display_power, remote_features._write_audio_state, remote_features._lock_workstation = originals

    def test_unknown_setting_is_not_reported_as_success(self):
        result = remote_features.apply_remote_setting(
            FakeSession(), {"key": "made_up_setting", "enabled": True}
        )
        self.assertFalse(result["supported"])


if __name__ == "__main__":
    unittest.main()

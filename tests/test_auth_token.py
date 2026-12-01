from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from windows.auth_token import load_or_create_token, verify_token


class AuthTokenTests(unittest.TestCase):
    def test_token_is_created_and_persisted(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "auth.token"
            first = load_or_create_token(path)
            second = load_or_create_token(path)
            self.assertGreaterEqual(len(first), 40)
            self.assertEqual(first, second)
            self.assertEqual(path.read_text(encoding="utf-8").strip(), first)

    def test_verification_accepts_exact_token_only(self):
        self.assertTrue(verify_token("local-secret", "local-secret"))
        self.assertFalse(verify_token("wrong-secret", "local-secret"))
        self.assertFalse(verify_token("", "local-secret"))
        self.assertFalse(verify_token("local-secret", ""))

    def test_short_or_invalid_token_file_is_rotated(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "auth.token"
            path.write_text("short", encoding="utf-8")
            token = load_or_create_token(path)
            self.assertGreaterEqual(len(token), 40)
            self.assertNotEqual(token, "short")


if __name__ == "__main__":
    unittest.main()

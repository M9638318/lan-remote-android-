import hashlib
import tempfile
import unittest
from pathlib import Path

from windows.resume_store import ResumeStore


class ResumeStoreTests(unittest.TestCase):
    def test_out_of_order_chunks_resume_and_finalize(self):
        payload = b"abcdefgh" * 10000
        chunk_size = 16384
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / "staging"
            output = Path(temp) / "received"
            store = ResumeStore(root)
            digest = hashlib.sha256(payload).hexdigest()
            store.begin("transfer_0001", "sample.bin", len(payload), digest, chunk_size)
            chunks = [payload[i:i + chunk_size] for i in range(0, len(payload), chunk_size)]
            order = list(reversed(range(len(chunks))))
            for index in order:
                data = chunks[index]
                store.accept_chunk("transfer_0001", index, data, hashlib.sha256(data).hexdigest())
            self.assertEqual(store.missing_ranges("transfer_0001"), [])
            result = store.finalize("transfer_0001", output)
            self.assertEqual(result.read_bytes(), payload)
            self.assertFalse((root / "transfer_0001.json").exists())

    def test_missing_ranges_and_duplicate_chunk_are_idempotent(self):
        payload = b"x" * 40
        with tempfile.TemporaryDirectory() as temp:
            store = ResumeStore(Path(temp), max_file_size=1000)
            store.begin("transfer_0002", "x.bin", len(payload), hashlib.sha256(payload).hexdigest(), 16 * 1024)
            chunk_hash = hashlib.sha256(payload).hexdigest()
            self.assertTrue(store.accept_chunk("transfer_0002", 0, payload, chunk_hash))
            self.assertFalse(store.accept_chunk("transfer_0002", 0, payload, chunk_hash))
            self.assertEqual(store.missing_ranges("transfer_0002"), [])

    def test_rejects_bad_chunk_hash_and_metadata_collision(self):
        with tempfile.TemporaryDirectory() as temp:
            store = ResumeStore(Path(temp), max_file_size=1000)
            digest = hashlib.sha256(b"abc").hexdigest()
            store.begin("transfer_0003", "a.bin", 3, digest, 16384)
            with self.assertRaises(ValueError):
                store.accept_chunk("transfer_0003", 0, b"abc", "0" * 64)
            with self.assertRaises(ValueError):
                store.begin("transfer_0003", "b.bin", 3, digest, 16384)

    def test_missing_chunks_block_finalize(self):
        payload = b"abcdefghij"
        with tempfile.TemporaryDirectory() as temp:
            store = ResumeStore(Path(temp) / "stage", max_file_size=1000)
            store.begin("transfer_0004", "a.bin", len(payload), hashlib.sha256(payload).hexdigest(), 16384)
            with self.assertRaises(ValueError):
                store.finalize("transfer_0004", Path(temp) / "out")

    def test_resume_after_process_restart_requests_only_missing_ranges(self):
        payload = bytes(range(256)) * 300
        chunk_size = 16384
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / "staging"
            digest = hashlib.sha256(payload).hexdigest()
            first = ResumeStore(root)
            first.begin("transfer_0005", "resumable.dat", len(payload), digest, chunk_size)
            chunks = [payload[i:i + chunk_size] for i in range(0, len(payload), chunk_size)]
            for index in (0, 2, 3):
                chunk = chunks[index]
                first.accept_chunk("transfer_0005", index, chunk, hashlib.sha256(chunk).hexdigest())

            after_restart = ResumeStore(root)
            self.assertEqual(
                [(r.first, r.last_inclusive) for r in after_restart.missing_ranges("transfer_0005")],
                [(1, 1), (4, 4)]
            )
            for index in (1, 4):
                chunk = chunks[index]
                after_restart.accept_chunk("transfer_0005", index, chunk, hashlib.sha256(chunk).hexdigest())
            result = after_restart.finalize("transfer_0005", Path(temp) / "out")
            self.assertEqual(result.read_bytes(), payload)


if __name__ == "__main__":
    unittest.main()

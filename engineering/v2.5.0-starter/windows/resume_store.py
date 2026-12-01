"""Persistent receiver-side chunk ledger for LAN Touchpad protocol v3."""
from __future__ import annotations

import base64
import hashlib
import json
import os
import re
import threading
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable

MAX_FILE_SIZE = 20 * 1024 * 1024 * 1024
_ID_RE = re.compile(r"^[A-Za-z0-9_-]{8,80}$")
_HASH_RE = re.compile(r"^[0-9a-fA-F]{64}$")


@dataclass(frozen=True)
class MissingRange:
    first: int
    last_inclusive: int


class ResumeStore:
    """Stores .part data plus an atomically-written manifest under a private directory.

    Chunks are random-access writes. Replayed chunks are idempotent only when their SHA-256
    matches the already committed chunk. A final whole-file SHA-256 is always mandatory.
    """

    def __init__(self, root: Path, max_file_size: int = MAX_FILE_SIZE) -> None:
        self.root = Path(root)
        self.root.mkdir(parents=True, exist_ok=True)
        self.max_file_size = max_file_size
        self._lock = threading.RLock()

    def begin(self, transfer_id: str, name: str, size: int, sha256: str, chunk_size: int = 256 * 1024) -> Path:
        self._validate_id(transfer_id)
        if not isinstance(size, int) or size < 0 or size > self.max_file_size:
            raise ValueError("文件大小无效或超过限制")
        if not 16 * 1024 <= chunk_size <= 1024 * 1024:
            raise ValueError("分块大小必须在 16 KiB 到 1 MiB 之间")
        if not _HASH_RE.fullmatch(str(sha256)):
            raise ValueError("需要有效的完整文件 SHA-256")
        safe_name = self.safe_filename(name)
        with self._lock:
            manifest_path = self._manifest_path(transfer_id)
            part_path = self._part_path(transfer_id)
            if manifest_path.exists():
                manifest = self._read_manifest(transfer_id)
                expected = (safe_name, size, sha256.lower(), chunk_size)
                actual = (manifest["name"], manifest["size"], manifest["sha256"], manifest["chunk_size"])
                if actual != expected:
                    raise ValueError("已有传输 ID 与新文件元数据不一致")
                if not part_path.exists() or part_path.stat().st_size != size:
                    raise ValueError("已有断点文件缺失或长度不正确")
                return part_path

            with part_path.open("wb") as stream:
                stream.truncate(size)
                stream.flush()
                os.fsync(stream.fileno())
            self._write_manifest(transfer_id, {
                "schema": 2,
                "transfer_id": transfer_id,
                "name": safe_name,
                "size": size,
                "sha256": sha256.lower(),
                "chunk_size": chunk_size,
                "received_bits": base64.b64encode(bytes((self.chunk_count(size, chunk_size) + 7) // 8)).decode("ascii"),
            })
            return part_path

    def accept_chunk(self, transfer_id: str, index: int, data: bytes, chunk_sha256: str) -> bool:
        if not _HASH_RE.fullmatch(str(chunk_sha256)):
            raise ValueError("分块 SHA-256 无效")
        actual_hash = hashlib.sha256(data).hexdigest()
        if not actual_hash == chunk_sha256.lower():
            raise ValueError("分块 SHA-256 校验失败")
        with self._lock:
            manifest = self._read_manifest(transfer_id)
            count = self.chunk_count(manifest["size"], manifest["chunk_size"])
            if not isinstance(index, int) or index < 0 or index >= count:
                raise ValueError("分块编号越界")
            offset = index * manifest["chunk_size"]
            expected_length = min(manifest["chunk_size"], manifest["size"] - offset)
            if len(data) != expected_length:
                raise ValueError("分块长度不正确")
            bits = self._decode_bits(manifest, count)
            if self._bit_is_set(bits, index):
                with self._part_path(transfer_id).open("rb") as stream:
                    stream.seek(offset)
                    previous = stream.read(expected_length)
                if hashlib.sha256(previous).hexdigest() != actual_hash:
                    raise ValueError("重复分块内容不一致")
                return False

            with self._part_path(transfer_id).open("r+b") as stream:
                stream.seek(offset)
                stream.write(data)
                stream.flush()
                os.fsync(stream.fileno())
            bits[index // 8] |= 1 << (index % 8)
            manifest["received_bits"] = base64.b64encode(bits).decode("ascii")
            self._write_manifest(transfer_id, manifest)
            return True

    def missing_ranges(self, transfer_id: str) -> list[MissingRange]:
        with self._lock:
            manifest = self._read_manifest(transfer_id)
            count = self.chunk_count(manifest["size"], manifest["chunk_size"])
            bits = self._decode_bits(manifest, count)
            result: list[MissingRange] = []
            start: int | None = None
            for index in range(count):
                if not self._bit_is_set(bits, index) and start is None:
                    start = index
                is_last_missing = start is not None and (index == count - 1 or self._bit_is_set(bits, index + 1))
                if is_last_missing:
                    result.append(MissingRange(start, index))
                    start = None
            return result

    def finalize(self, transfer_id: str, destination: Path) -> Path:
        with self._lock:
            manifest = self._read_manifest(transfer_id)
            if self.missing_ranges(transfer_id):
                raise ValueError("仍有分块缺失，不能完成文件")
            part = self._part_path(transfer_id)
            if not part.is_file() or part.stat().st_size != manifest["size"]:
                raise ValueError("临时文件长度不正确")
            digest = self.hash_file(part)
            if digest != manifest["sha256"]:
                raise ValueError("完整文件 SHA-256 校验失败")
            destination = Path(destination)
            destination.mkdir(parents=True, exist_ok=True)
            target = self.unique_target(destination, manifest["name"])
            os.replace(part, target)
            self._manifest_path(transfer_id).unlink(missing_ok=True)
            return target

    def discard(self, transfer_id: str) -> None:
        self._validate_id(transfer_id)
        with self._lock:
            self._part_path(transfer_id).unlink(missing_ok=True)
            self._manifest_path(transfer_id).unlink(missing_ok=True)

    def _read_manifest(self, transfer_id: str) -> dict:
        self._validate_id(transfer_id)
        path = self._manifest_path(transfer_id)
        if not path.is_file():
            raise FileNotFoundError("找不到可恢复的传输记录")
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise ValueError(f"断点记录损坏：{exc}") from exc
        if not isinstance(data, dict) or data.get("schema") != 2 or data.get("transfer_id") != transfer_id or not isinstance(data.get("received_bits"), str):
            raise ValueError("断点记录格式无效")
        return data

    @staticmethod
    def _decode_bits(manifest: dict, count: int) -> bytearray:
        try:
            bits = bytearray(base64.b64decode(manifest["received_bits"], validate=True))
        except (ValueError, TypeError) as exc:
            raise ValueError("断点位图损坏") from exc
        if len(bits) != (count + 7) // 8:
            raise ValueError("断点位图长度不正确")
        return bits

    @staticmethod
    def _bit_is_set(bits: bytearray, index: int) -> bool:
        return bool(bits[index // 8] & (1 << (index % 8)))

    def _write_manifest(self, transfer_id: str, data: dict) -> None:
        path = self._manifest_path(transfer_id)
        temp = path.with_suffix(".json.tmp")
        with temp.open("w", encoding="utf-8", newline="\n") as stream:
            stream.write(json.dumps(data, ensure_ascii=False, separators=(",", ":")))
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temp, path)

    def _manifest_path(self, transfer_id: str) -> Path:
        return self.root / f"{transfer_id}.json"

    def _part_path(self, transfer_id: str) -> Path:
        return self.root / f"{transfer_id}.part"

    @staticmethod
    def chunk_count(size: int, chunk_size: int) -> int:
        return 0 if size == 0 else (size + chunk_size - 1) // chunk_size

    @staticmethod
    def hash_file(path: Path) -> str:
        digest = hashlib.sha256()
        with Path(path).open("rb") as stream:
            for block in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(block)
        return digest.hexdigest()

    @staticmethod
    def safe_filename(name: str) -> str:
        leaf = str(name).replace("\\", "/").split("/")[-1]
        leaf = re.sub(r'[<>:"/\\|?*\x00-\x1f]', "_", leaf).strip(" .")[:180]
        return leaf or "received_file"

    @staticmethod
    def unique_target(directory: Path, name: str) -> Path:
        candidate = directory / name
        if not candidate.exists():
            return candidate
        stem, suffix = candidate.stem, candidate.suffix
        index = 1
        while True:
            candidate = directory / f"{stem} ({index}){suffix}"
            if not candidate.exists():
                return candidate
            index += 1

    @staticmethod
    def _validate_id(transfer_id: str) -> None:
        if not isinstance(transfer_id, str) or not _ID_RE.fullmatch(transfer_id):
            raise ValueError("传输 ID 格式无效")

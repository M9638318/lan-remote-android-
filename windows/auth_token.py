"""Local LAN pairing-token storage and constant-time verification."""
from __future__ import annotations

import hmac
import os
import secrets
from pathlib import Path


def load_or_create_token(path: Path) -> str:
    """Load a sufficiently strong token or create one atomically."""
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    try:
        existing = path.read_text(encoding="utf-8").strip()
    except FileNotFoundError:
        existing = ""
    except OSError as exc:
        raise RuntimeError(f"无法读取局域网连接令牌文件：{exc}") from exc

    if len(existing) >= 40:
        return existing

    token = secrets.token_urlsafe(32)
    temporary = path.with_suffix(path.suffix + ".tmp")
    try:
        temporary.write_text(token + "\n", encoding="utf-8", newline="\n")
        os.replace(temporary, path)
    except OSError as exc:
        temporary.unlink(missing_ok=True)
        raise RuntimeError(f"无法创建局域网连接令牌：{exc}") from exc
    return token


def verify_token(supplied: str, expected: str) -> bool:
    """Compare token values without leaking the first differing byte position."""
    if not supplied or not expected:
        return False
    return hmac.compare_digest(str(supplied).encode("utf-8"), str(expected).encode("utf-8"))

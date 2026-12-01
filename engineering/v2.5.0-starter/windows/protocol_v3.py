"""Protocol-v3 input validation and normalized-to-physical coordinate mapping."""
from __future__ import annotations

from typing import Any

MAX_TOUCH_CONTACTS = 10
ALLOWED_PHASES = {"down", "move", "up"}


def validate_touch_frame(message: dict[str, Any]) -> list[dict[str, Any]]:
    if message.get("type") != "touch_frame":
        raise ValueError("消息类型不是 touch_frame")
    seq = message.get("seq")
    display = message.get("display")
    event_time_ms = message.get("event_time_ms")
    contacts = message.get("contacts")
    if not isinstance(seq, int) or seq < 0:
        raise ValueError("touch_frame.seq 无效")
    if not isinstance(display, int) or display < 0:
        raise ValueError("touch_frame.display 无效")
    if not isinstance(event_time_ms, int) or event_time_ms < 0:
        raise ValueError("touch_frame.event_time_ms 无效")
    if not isinstance(contacts, list) or not 1 <= len(contacts) <= MAX_TOUCH_CONTACTS:
        raise ValueError("触点数量必须在 1 到 10 之间")
    seen: set[int] = set()
    clean: list[dict[str, Any]] = []
    for contact in contacts:
        if not isinstance(contact, dict):
            raise ValueError("触点必须是对象")
        pointer_id = contact.get("id")
        phase = str(contact.get("phase", "")).lower()
        x, y = contact.get("x"), contact.get("y")
        pressure = contact.get("pressure", 0.5)
        orientation = contact.get("orientation_deg", 0)
        primary = contact.get("primary", False)
        if not isinstance(pointer_id, int) or pointer_id < 0 or pointer_id > 0xFFFFFFFF:
            raise ValueError("触点 ID 无效")
        if pointer_id in seen:
            raise ValueError("同一帧中出现重复触点 ID")
        seen.add(pointer_id)
        if phase not in ALLOWED_PHASES:
            raise ValueError("触点 phase 必须是 down/move/up")
        if not isinstance(x, (int, float)) or not isinstance(y, (int, float)):
            raise ValueError("触点坐标无效")
        if not 0.0 <= float(x) <= 1.0 or not 0.0 <= float(y) <= 1.0:
            raise ValueError("触点坐标必须归一化到 0..1")
        if not isinstance(pressure, (int, float)) or not 0 <= float(pressure) <= 1:
            raise ValueError("pressure 必须在 0..1")
        if not isinstance(orientation, int) or not 0 <= orientation <= 359:
            raise ValueError("orientation_deg 必须在 0..359")
        if not isinstance(primary, bool):
            raise ValueError("primary 必须是布尔值")
        clean.append({"id": pointer_id, "phase": phase, "x": float(x), "y": float(y),
                      "pressure": float(pressure), "orientation": orientation, "primary": primary})
    if sum(1 for item in clean if item["primary"]) != 1:
        raise ValueError("每个 touch_frame 必须且只能有一个 primary 触点")
    return clean


def to_physical_contacts(contacts: list[dict[str, Any]], monitor: dict[str, Any]) -> list[dict[str, Any]]:
    """Translate monitor-relative normalized contacts into physical virtual-desktop pixels."""
    left, top = int(monitor["left"]), int(monitor["top"])
    width, height = int(monitor["width"]), int(monitor["height"])
    if width <= 0 or height <= 0:
        raise ValueError("显示器物理尺寸无效")
    result = []
    primary_ids = [item["id"] for item in contacts if item.get("primary") is True]
    primary_id = primary_ids[0] if len(primary_ids) == 1 else None
    if primary_id is None:
        raise ValueError("touch frame 必须恰好指定一个 primary 触点")
    for item in contacts:
        x = min(1.0, max(0.0, float(item["x"])))
        y = min(1.0, max(0.0, float(item["y"])))
        result.append({
            "id": int(item["id"]),
            "phase": item["phase"],
            "x": left + int(round(x * max(0, width - 1))),
            "y": top + int(round(y * max(0, height - 1))),
            "pressure": int(round(float(item.get("pressure", 0.5)) * 1024)),
            "orientation": int(item.get("orientation", 0)),
            "primary": item["id"] == primary_id,
        })
    return result

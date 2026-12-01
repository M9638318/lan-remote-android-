"""Windows-only remote session settings with explicit capability reporting.

This module intentionally does not implement Windows password storage or login
bypass. Those settings remain unavailable until a secure credential-provider
flow is designed and reviewed.
"""
from __future__ import annotations

import ctypes
import os
from typing import Any


def _set_display_power(power_on: bool) -> None:
    """Ask Windows to power the physical display off/on (not to lock the session)."""
    if os.name != "nt":
        raise OSError("被控端防窥模式仅支持 Windows")
    user32 = ctypes.WinDLL("user32", use_last_error=True)
    hwnd_broadcast = 0xFFFF
    wm_syscommand = 0x0112
    sc_monitorpower = 0xF170
    smto_abortifhung = 0x0002
    power = -1 if power_on else 2
    result = ctypes.c_size_t()
    ok = user32.SendMessageTimeoutW(
        hwnd_broadcast,
        wm_syscommand,
        sc_monitorpower,
        power,
        smto_abortifhung,
        3000,
        ctypes.byref(result),
    )
    if not ok:
        raise ctypes.WinError(ctypes.get_last_error())


def _lock_workstation() -> None:
    if os.name != "nt":
        raise OSError("远程结束后锁屏仅支持 Windows")
    if not ctypes.WinDLL("user32", use_last_error=True).LockWorkStation():
        raise ctypes.WinError(ctypes.get_last_error())


def _audio_endpoint() -> tuple[Any, Any]:
    """Return (COM module, endpoint volume interface) on the current worker thread."""
    import comtypes
    from pycaw.pycaw import AudioUtilities

    comtypes.CoInitialize()
    try:
        device = AudioUtilities.GetSpeakers()
        endpoint = device.EndpointVolume
        return comtypes, endpoint
    except Exception:
        comtypes.CoUninitialize()
        raise


def _read_audio_state() -> tuple[bool, float]:
    comtypes, endpoint = _audio_endpoint()
    try:
        return bool(endpoint.GetMute()), float(endpoint.GetMasterVolumeLevelScalar())
    finally:
        comtypes.CoUninitialize()


def _write_audio_state(muted: bool, volume: float) -> None:
    comtypes, endpoint = _audio_endpoint()
    try:
        endpoint.SetMasterVolumeLevelScalar(max(0.0, min(1.0, volume)), None)
        endpoint.SetMute(1 if muted else 0, None)
    finally:
        comtypes.CoUninitialize()


def apply_remote_setting(session: Any, data: dict[str, Any]) -> dict[str, Any]:
    key = str(data.get("key", ""))
    enabled = bool(data.get("enabled", False))

    if key == "lock_after_session":
        session.lock_after_session = enabled
    elif key == "restore_audio":
        session.restore_audio = enabled
    elif key == "mute_host":
        if enabled:
            if getattr(session, "audio_snapshot", None) is None:
                session.audio_snapshot = _read_audio_state()
            _write_audio_state(True, session.audio_snapshot[1])
            session.host_muted = True
        else:
            snapshot = getattr(session, "audio_snapshot", None)
            if snapshot is not None:
                _write_audio_state(snapshot[0], snapshot[1])
                session.audio_snapshot = None
            session.host_muted = False
    elif key == "privacy_screen":
        _set_display_power(not enabled)
        session.privacy_screen_enabled = enabled
    else:
        return {
            "type": "remote_setting_ack",
            "key": key,
            "enabled": enabled,
            "supported": False,
            "message": "该功能尚未接入当前 Windows 服务端，设置未生效。",
        }

    return {
        "type": "remote_setting_ack",
        "key": key,
        "enabled": enabled,
        "supported": True,
        "message": "设置已应用",
    }


def cleanup_remote_settings(session: Any) -> None:
    """Restore temporary host state before the remote session is discarded."""
    if getattr(session, "privacy_screen_enabled", False):
        try:
            _set_display_power(True)
        except Exception as exc:  # recovery is best effort; the UI already warns users
            print(f"[安全] 恢复被控端显示器失败：{exc}")
        session.privacy_screen_enabled = False

    snapshot = getattr(session, "audio_snapshot", None)
    if snapshot is not None and getattr(session, "restore_audio", True):
        try:
            _write_audio_state(snapshot[0], snapshot[1])
        except Exception as exc:
            print(f"[音频] 恢复被控端声音设置失败：{exc}")
        session.audio_snapshot = None

    if getattr(session, "lock_after_session", False):
        try:
            _lock_workstation()
        except Exception as exc:
            print(f"[安全] 被控端锁屏失败：{exc}")

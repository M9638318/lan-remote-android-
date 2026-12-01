"""Physical-pixel monitor geometry and Per-Monitor-V2 DPI helpers for Windows."""
from __future__ import annotations

import ctypes
import os
from ctypes import wintypes

DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2 = ctypes.c_void_p(-4)
MONITOR_DEFAULTTONEAREST = 2


class RECT(ctypes.Structure):
    _fields_ = [("left", wintypes.LONG), ("top", wintypes.LONG),
                ("right", wintypes.LONG), ("bottom", wintypes.LONG)]


class MONITORINFOEXW(ctypes.Structure):
    _fields_ = [
        ("cbSize", wintypes.DWORD),
        ("rcMonitor", RECT),
        ("rcWork", RECT),
        ("dwFlags", wintypes.DWORD),
        ("szDevice", wintypes.WCHAR * 32),
    ]


def enable_per_monitor_v2() -> bool:
    """Call before creating Tk, MSS, or any HWND. Manifest should also declare PMv2."""
    if os.name != "nt":
        return False
    user32 = ctypes.WinDLL("user32", use_last_error=True)
    setter = user32.SetProcessDpiAwarenessContext
    setter.argtypes = [ctypes.c_void_p]
    setter.restype = wintypes.BOOL
    return bool(setter(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2))


def enumerate_monitors() -> list[dict]:
    if os.name != "nt":
        return []
    user32 = ctypes.WinDLL("user32", use_last_error=True)
    shcore = ctypes.WinDLL("shcore", use_last_error=True)
    monitors: list[dict] = []
    callback_type = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HMONITOR, wintypes.HDC, ctypes.POINTER(RECT), wintypes.LPARAM)

    get_monitor_info = user32.GetMonitorInfoW
    get_monitor_info.argtypes = [wintypes.HMONITOR, ctypes.POINTER(MONITORINFOEXW)]
    get_monitor_info.restype = wintypes.BOOL
    get_dpi = getattr(shcore, "GetDpiForMonitor", None)
    if get_dpi:
        get_dpi.argtypes = [wintypes.HMONITOR, ctypes.c_int, ctypes.POINTER(wintypes.UINT), ctypes.POINTER(wintypes.UINT)]
        get_dpi.restype = ctypes.c_long

    def callback(handle, _dc, _rect, _data):
        info = MONITORINFOEXW()
        info.cbSize = ctypes.sizeof(info)
        if not get_monitor_info(handle, ctypes.byref(info)):
            return True
        bounds = info.rcMonitor
        dpi_x = dpi_y = 96
        if get_dpi:
            x = wintypes.UINT(96)
            y = wintypes.UINT(96)
            if get_dpi(handle, 0, ctypes.byref(x), ctypes.byref(y)) == 0:
                dpi_x, dpi_y = int(x.value), int(y.value)
        monitors.append({
            "device": info.szDevice,
            "left": int(bounds.left),
            "top": int(bounds.top),
            "right": int(bounds.right),
            "bottom": int(bounds.bottom),
            "width": int(bounds.right - bounds.left),
            "height": int(bounds.bottom - bounds.top),
            "dpi_x": dpi_x,
            "dpi_y": dpi_y,
            "scale_x": round(dpi_x / 96.0, 3),
            "scale_y": round(dpi_y / 96.0, 3),
            "primary": bool(info.dwFlags & 1),
        })
        return True

    callback_ref = callback_type(callback)
    if not user32.EnumDisplayMonitors(None, None, callback_ref, 0):
        raise ctypes.WinError(ctypes.get_last_error())
    return monitors


def map_normalized_to_desktop(x: float, y: float, monitor: dict) -> tuple[int, int]:
    """Map 0..1 monitor-local coordinates to virtual-desktop physical pixels.

    Negative monitor origins are valid and must not be clamped to zero.
    """
    nx = min(1.0, max(0.0, float(x)))
    ny = min(1.0, max(0.0, float(y)))
    px = int(round(monitor["left"] + nx * max(0, monitor["width"] - 1)))
    py = int(round(monitor["top"] + ny * max(0, monitor["height"] - 1)))
    return px, py

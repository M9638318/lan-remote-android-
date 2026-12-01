"""Optional native Windows multi-touch injection bridge."""
from __future__ import annotations

import ctypes
import os
import sys
from ctypes import wintypes
from pathlib import Path


class _TouchContact(ctypes.Structure):
    _fields_ = [
        ("id", wintypes.UINT),
        ("x", wintypes.LONG),
        ("y", wintypes.LONG),
        ("phase", wintypes.UINT),
        ("pressure", wintypes.UINT),
        ("orientation", wintypes.UINT),
        ("primary", wintypes.BOOL),
    ]


class TouchInjector:
    def __init__(self, library_path: Path | None = None, max_contacts: int = 10) -> None:
        if os.name != "nt":
            raise OSError("Windows touch injection is only available on Windows")
        if library_path is None:
            base = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
            library_path = base / "LanTouchInjector.dll"
        self._dll = ctypes.WinDLL(str(library_path), use_last_error=True)
        self._dll.LT_Initialize.argtypes = [wintypes.UINT]
        self._dll.LT_Initialize.restype = wintypes.BOOL
        self._dll.LT_Inject.argtypes = [ctypes.POINTER(_TouchContact), wintypes.UINT]
        self._dll.LT_Inject.restype = wintypes.BOOL
        self._dll.LT_LastError.argtypes = []
        self._dll.LT_LastError.restype = wintypes.DWORD
        self._dll.LT_Shutdown.argtypes = []
        self._dll.LT_Shutdown.restype = None
        if not self._dll.LT_Initialize(max_contacts):
            raise ctypes.WinError(int(self._dll.LT_LastError()))

    def inject(self, contacts: list[dict]) -> None:
        if not contacts:
            raise ValueError("touch frame must include at least one contact")
        phases = {"down": 0, "move": 1, "up": 2}
        frame = (_TouchContact * len(contacts))()
        for index, contact in enumerate(contacts):
            phase = str(contact.get("phase", "move")).lower()
            if phase not in phases:
                raise ValueError(f"invalid touch phase: {phase}")
            frame[index] = _TouchContact(
                int(contact["id"]), int(contact["x"]), int(contact["y"]), phases[phase],
                max(0, min(1024, int(contact.get("pressure", 512)))),
                max(0, min(359, int(contact.get("orientation", 0)))),
                bool(contact.get("primary", False)),
            )
        if not self._dll.LT_Inject(frame, len(contacts)):
            raise ctypes.WinError(int(self._dll.LT_LastError()))

    def close(self) -> None:
        self._dll.LT_Shutdown()

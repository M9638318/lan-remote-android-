"""FFmpeg H.264 encoder discovery and low-latency command construction.

This module probes the actual ffmpeg binary at runtime. It never assumes that a detected
NVIDIA/Intel/AMD GPU exposes a usable encoder. JPEG remains the caller's fallback.
"""
from __future__ import annotations

import re
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path

PREFERENCE = ("h264_nvenc", "h264_qsv", "h264_amf", "libx264")


@dataclass(frozen=True)
class EncoderChoice:
    name: str
    hardware: bool
    description: str


def resolve_ffmpeg(app_dir: Path | None = None) -> str | None:
    candidates = []
    if app_dir is not None:
        candidates.append(Path(app_dir) / "ffmpeg.exe")
    candidates.append(Path(__file__).resolve().parent / "ffmpeg.exe")
    for candidate in candidates:
        if candidate.is_file():
            return str(candidate)
    return shutil.which("ffmpeg")


def available_encoders(ffmpeg: str) -> set[str]:
    try:
        result = subprocess.run(
            [ffmpeg, "-hide_banner", "-encoders"], capture_output=True, text=True,
            encoding="utf-8", errors="replace", timeout=8, check=False
        )
    except (OSError, subprocess.TimeoutExpired):
        return set()
    found = set()
    for name in ("h264_nvenc", "h264_qsv", "h264_amf", "libx264"):
        if re.search(rf"\b{re.escape(name)}\b", result.stdout):
            found.add(name)
    return found


def choose_encoder(encoders: set[str], preference: tuple[str, ...] = PREFERENCE) -> EncoderChoice | None:
    for name in preference:
        if name in encoders:
            hardware = name != "libx264"
            descriptions = {
                "h264_nvenc": "NVIDIA NVENC 硬件编码",
                "h264_qsv": "Intel Quick Sync 硬件编码",
                "h264_amf": "AMD AMF 硬件编码",
                "libx264": "CPU 软件编码（兼容回退）",
            }
            return EncoderChoice(name, hardware, descriptions[name])
    return None


def build_rawvideo_command(
    ffmpeg: str,
    encoder: EncoderChoice,
    width: int,
    height: int,
    fps: int,
    bitrate_mbps: int,
) -> list[str]:
    if width <= 0 or height <= 0 or width % 2 or height % 2:
        raise ValueError("H.264 NV12/YUV420 编码尺寸必须为正偶数")
    if fps not in (15, 30, 60, 90, 120, 144):
        raise ValueError("不支持的请求帧率")
    if not 1 <= bitrate_mbps <= 80:
        raise ValueError("码率范围无效")
    command = [
        ffmpeg, "-hide_banner", "-loglevel", "warning", "-nostdin",
        "-f", "rawvideo", "-pix_fmt", "bgr24", "-video_size", f"{width}x{height}",
        "-framerate", str(fps), "-i", "pipe:0", "-an", "-pix_fmt", "yuv420p",
        "-bf", "0", "-g", str(max(fps, 1)), "-b:v", f"{bitrate_mbps}M",
        "-maxrate", f"{bitrate_mbps}M", "-bufsize", f"{max(bitrate_mbps, 1)}M",
    ]
    if encoder.name == "h264_nvenc":
        command += ["-preset", "p1", "-tune", "ull", "-rc", "cbr"]
    elif encoder.name == "h264_qsv":
        command += ["-preset", "veryfast", "-look_ahead", "0"]
    elif encoder.name == "h264_amf":
        command += ["-usage", "ultralowlatency", "-quality", "speed", "-rc", "cbr"]
    elif encoder.name == "libx264":
        command += ["-preset", "ultrafast", "-tune", "zerolatency", "-x264-params", "bframes=0:scenecut=0:repeat-headers=1:aud=1"]
    else:
        raise ValueError(f"未知编码器：{encoder.name}")
    command += ["-c:v", encoder.name, "-f", "h264", "pipe:1"]
    return command


def probe_encoder(ffmpeg: str, preference: tuple[str, ...] = PREFERENCE) -> EncoderChoice | None:
    return choose_encoder(available_encoders(ffmpeg), preference)

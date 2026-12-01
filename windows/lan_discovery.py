from __future__ import annotations

import asyncio
import ipaddress
import json
import os
import socket
import subprocess
import uuid
from functools import lru_cache
from typing import Any

DISCOVERY_PORT = 8766


def is_rfc1918_ipv4(value: str) -> bool:
    try:
        address = ipaddress.IPv4Address(value)
    except (ipaddress.AddressValueError, TypeError):
        return False
    return any(address in network for network in (
        ipaddress.IPv4Network("10.0.0.0/8"),
        ipaddress.IPv4Network("172.16.0.0/12"),
        ipaddress.IPv4Network("192.168.0.0/16"),
    ))


def is_private_network_category(value: str) -> bool:
    return str(value or "").strip().casefold() == "private"


@lru_cache(maxsize=32)
def windows_network_category(local_ipv4: str) -> str:
    """Read the category for the exact adapter used to reach a peer; fail closed."""
    if os.name != "nt" or not is_rfc1918_ipv4(local_ipv4):
        return ""
    script = (
        "$ip='" + local_ipv4 + "'; "
        "$a=Get-NetIPAddress -AddressFamily IPv4 -IPAddress $ip -ErrorAction Stop | Select-Object -First 1; "
        "if ($null -eq $a) { exit 2 }; "
        "$p=Get-NetConnectionProfile -InterfaceIndex $a.InterfaceIndex -ErrorAction Stop | Select-Object -First 1; "
        "if ($null -eq $p) { exit 3 }; "
        "[Console]::Write($p.NetworkCategory)"
    )
    try:
        result = subprocess.run(
            ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script],
            capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=4,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )
        return result.stdout.strip() if result.returncode == 0 else ""
    except (OSError, subprocess.TimeoutExpired):
        return ""


def local_ipv4_for_peer(peer_ipv4: str) -> str:
    if not is_rfc1918_ipv4(peer_ipv4):
        return ""
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.connect((peer_ipv4, 9))
            local = probe.getsockname()[0]
        return local if is_rfc1918_ipv4(local) else ""
    except OSError:
        return ""


def is_trusted_private_peer(remote_address: Any) -> bool:
    """Allow a blank-token handshake only over a Windows Private RFC1918 adapter."""
    try:
        peer = remote_address[0] if isinstance(remote_address, (tuple, list)) else str(remote_address)
        peer = str(peer).split("%", 1)[0]
    except Exception:
        return False
    if not is_rfc1918_ipv4(peer):
        return False
    local = local_ipv4_for_peer(peer)
    if not local:
        return False
    return is_private_network_category(windows_network_category(local))


def local_ipv4_addresses() -> list[str]:
    found: set[str] = set()
    try:
        for item in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            value = item[4][0]
            if is_rfc1918_ipv4(value):
                found.add(value)
    except OSError:
        pass
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.connect(("192.0.2.1", 9))
            value = probe.getsockname()[0]
            if is_rfc1918_ipv4(value):
                found.add(value)
    except OSError:
        pass
    return sorted(found)


def build_discovery_packet(name: str, port: int = 8765, server_id: str | None = None) -> bytes:
    payload = {
        "type": "lan_touchpad_discovery",
        "name": str(name or "Windows 电脑")[:80],
        "port": int(port),
        "protocol_version": 2,
        "server_version": "2.4.0",
        "server_id": server_id or str(uuid.getnode()),
    }
    return json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")


def broadcast_once(packet: bytes) -> None:
    if os.name != "nt":
        return
    for address in local_ipv4_addresses():
        if not is_private_network_category(windows_network_category(address)):
            continue
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
            sock.bind((address, 0))
            sock.sendto(packet, ("255.255.255.255", DISCOVERY_PORT))
        except OSError:
            pass
        finally:
            sock.close()


async def broadcast_loop(stop_event: asyncio.Event, port: int = 8765) -> None:
    packet = build_discovery_packet(socket.gethostname(), port)
    while not stop_event.is_set():
        try:
            await asyncio.to_thread(broadcast_once, packet)
        except Exception:
            # Discovery is optional; the WebSocket server remains available for manual fallback.
            pass
        try:
            await asyncio.wait_for(stop_event.wait(), timeout=1.6)
        except asyncio.TimeoutError:
            pass

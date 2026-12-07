#!/usr/bin/env python3
"""Expose stable Android Chrome CDP through an explicitly selected SDK ADB target.

First establish USB ADB or ADB over the existing SSH tunnel. No root required.
Run until Ctrl+C, or use --check for discovery validation and immediate cleanup.
Requires Python 3.11+ and Android SDK Platform-Tools (without adb -a).
"""
from __future__ import annotations
import argparse
import json
import http.client
import time
import socket
import os
import shutil
import subprocess
import threading
import urllib.request
from contextlib import contextmanager

SOCKET = "localabstract:chrome_devtools_remote"


def adb(executable: str, *args: str) -> str:
    result = subprocess.run([executable, *args], capture_output=True, text=True,
                            encoding="utf-8", errors="replace", timeout=15)
    if result.returncode:
        raise RuntimeError(result.stderr.strip() or result.stdout.strip() or "ADB failed")
    return result.stdout.strip()


def mappings(executable: str) -> list[tuple[str, str, str]]:
    return [tuple(parts) for line in adb(executable, "forward", "--list").splitlines()
            if len(parts := line.split()) == 3]


def discovery(port: int) -> dict:
    # Do not send loopback CDP traffic through an environment-configured proxy.
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    def read(path: str):
        with opener.open(f"http://127.0.0.1:{port}/json/{path}", timeout=5) as response:
            payload = response.read(1048577)
            if len(payload) > 1048576:
                raise ValueError("CDP discovery response is too large")
            return json.loads(payload)
    version, targets = read("version"), read("list")
    if not isinstance(version, dict) or not isinstance(version.get("Browser"), str):
        raise ValueError("The forwarded endpoint is not Chrome CDP")
    if not isinstance(targets, list):
        raise ValueError("Invalid Chrome CDP target list")
    return {"endpoint": f"http://127.0.0.1:{port}", "browser": version["Browser"],
            "protocolVersion": version.get("Protocol-Version"), "targetCount": len(targets)}


def listener_hosts(output: str, port: int, style: str) -> list[str]:
    hosts = []
    for line in output.splitlines():
        fields = line.split()
        if len(fields) < 4 or not any(value in ("LISTEN", "LISTENING") for value in fields):
            continue
        local = fields[1] if style == "windows" else fields[3]
        host, sep, number = local.rpartition(":")
        if sep and number == str(port):
            hosts.append(host)
    return hosts


def verify_loopback(port: int) -> None:
    if os.name == "nt":
        command, style = ["netstat", "-ano", "-p", "tcp"], "windows"
    elif shutil.which("ss"):
        command, style = ["ss", "-H", "-ltn"], "ss"
    else:
        command, style = ["netstat", "-lnt"], "netstat"
    result = subprocess.run(command, capture_output=True, text=True, timeout=5)
    hosts = listener_hosts(result.stdout, port, style)
    if result.returncode or not hosts:
        raise RuntimeError("Cannot verify CDP loopback listener; netstat (Windows) or ss/netstat (Linux) is required")
    if any(host not in ("127.0.0.1", "[::1]", "::1") for host in hosts):
        raise RuntimeError("ADB exposes the CDP port beyond loopback. Use an ADB server without -a")


def ready(port: int) -> dict:
    deadline = time.monotonic() + 5
    while True:
        try:
            return discovery(port)
        except (OSError, http.client.HTTPException) as error:
            if time.monotonic() >= deadline:
                raise RuntimeError("Chrome CDP is not ready. Open stable Chrome with a regular tab, keep it visible on the phone and verify ADB authorization") from error
            time.sleep(0.2)


@contextmanager
def forward(executable: str, serial: str, port: int):
    if not serial.strip() or not 1024 <= port <= 65535:
        raise ValueError("Select an explicit ADB target and a port from 1024 to 65535")
    if adb(executable, "-s", serial, "get-state") != "device":
        raise RuntimeError("Selected ADB target is not authorized/online")
    local = f"tcp:{port}"
    if any(row[1] == local for row in mappings(executable)):
        raise RuntimeError("Port already has an ADB forward; choose another --port")
    # Fail early for non-ADB listeners too; --no-rebind is the final race guard.
    with socket.socket() as reservation:
        reservation.bind(("127.0.0.1", port))
    adb(executable, "-s", serial, "forward", "--no-rebind", local, SOCKET)
    try:
        verify_loopback(port)
        # Never alter the browser or leak its tab URLs in CLI output.
        yield ready(port)
    finally:
        # A changed mapping belongs to somebody else. Never use remove-all.
        if (serial, local, SOCKET) in mappings(executable):
            adb(executable, "-s", serial, "forward", "--remove", local)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="Exact target from adb devices -l")
    parser.add_argument("--adb", default="adb", help="Existing SDK adb executable")
    parser.add_argument("--port", type=int, default=9222)
    parser.add_argument("--check", action="store_true", help="Verify CDP then remove this forward")
    args = parser.parse_args()
    try:
        with forward(args.adb, args.serial, args.port) as status:
            print(json.dumps(status, ensure_ascii=False), flush=True)
            if not args.check:
                print("CDP ready on loopback. Ctrl+C removes this forward.", flush=True)
                threading.Event().wait()
        return 0
    except KeyboardInterrupt:
        return 130
    except (OSError, RuntimeError, ValueError, http.client.HTTPException, subprocess.SubprocessError) as error:
        print(f"CDP unavailable: {error}", file=__import__("sys").stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())

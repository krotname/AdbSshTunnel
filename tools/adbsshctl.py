#!/usr/bin/env python3
"""Control the ADB SSH Tunnel app through its loopback JSON API.

The script opens a temporary SSH forward to the app's virtual control target
(127.0.0.1:19192) and speaks only the contract in docs/api/openapi.json.
"""
from __future__ import annotations

import argparse
import http.client
import json
import os
import shutil
import socket
import subprocess
import sys
import time
from pathlib import Path

API_TARGET = 19192
DEFAULT_SSH_PORT = 19191
OPENAPI = Path(__file__).resolve().parents[1] / "docs" / "api" / "openapi.json"
KINDS = ("wifi", "mobile", "bluetooth")

# One row per CLI action; the contract test checks that both directions match OpenAPI.
ROUTES = {
    "status": ("GET", "/v1/status"),
    "vpn-status": ("GET", "/v1/vpn/status"),
    "recovery-status": ("GET", "/v1/recovery/status"),
    "tunnel.show": ("GET", "/v1/tunnel"),
    "tunnel.set": ("PUT", "/v1/tunnel"),
    "networks.show": ("GET", "/v1/networks"),
    "networks.kind": ("GET", "/v1/networks/{kind}"),
    "networks.set": ("PUT", "/v1/networks/{kind}"),
    "networks.allow": ("POST", "/v1/networks/{kind}/allow"),
    "networks.revoke": ("POST", "/v1/networks/{kind}/revoke"),
    "keys.show": ("GET", "/v1/keys"),
    "keys.set": ("PUT", "/v1/keys"),
    "usb.show": ("GET", "/v1/usb"),
    "usb.set": ("PUT", "/v1/usb"),
    "bluetooth.show": ("GET", "/v1/bluetooth"),
    "bluetooth.set": ("PUT", "/v1/bluetooth"),
    "bluetooth.pair": ("POST", "/v1/bluetooth/pairing"),
    "adb.show": ("GET", "/v1/adb-mode"),
    "adb.set": ("PUT", "/v1/adb-mode"),
    "diagnostics": ("GET", "/v1/diagnostics"),
    "connection": ("GET", "/v1/connection"),
    "language.show": ("GET", "/v1/language"),
    "language.set": ("PUT", "/v1/language"),
}


class CliError(RuntimeError):
    """A local failure before an API call or while opening the SSH forward."""


class TransportError(CliError):
    """A transient transport failure: the tunnel may be restarting."""


class ApiError(CliError):
    """The API answered with a stable error envelope."""

    def __init__(self, status: int, envelope: dict):
        self.status = status
        self.envelope = envelope
        message = envelope.get("message") or envelope.get("error") or "API error"
        super().__init__(f"API {status}: {message} ({envelope.get('error', 'unknown')})")


def route(name: str, kind: str | None = None):
    method, path = ROUTES[name]
    if "{kind}" in path:
        if kind not in KINDS:
            joined = ", ".join(KINDS)
            raise CliError(f"kind must be one of {joined}")
        path = path.replace("{kind}", kind)
    return method, path


def request(local_port: int, method: str, path: str, token: str, payload=None, timeout: float = 30.0) -> dict:
    if not token:
        raise CliError("API token is required: pass --token or set ADBSSH_API_TOKEN")
    body = None if payload is None else json.dumps(payload, ensure_ascii=False).encode("utf-8")
    connection = http.client.HTTPConnection("127.0.0.1", local_port, timeout=timeout)
    try:
        headers = {"Authorization": "Bearer " + token, "Accept": "application/json"}
        if body is not None:
            headers["Content-Type"] = "application/json; charset=utf-8"
        connection.request(method, path, body=body, headers=headers)
        response = connection.getresponse()
        raw = response.read(1 << 20)
    except (OSError, http.client.HTTPException) as error:
        raise TransportError("API connection closed (the tunnel may be restarting): " + str(error)) from error
    finally:
        connection.close()
    try:
        envelope = json.loads(raw.decode("utf-8"))
    except (ValueError, UnicodeDecodeError) as error:
        raise CliError(f"API returned invalid JSON: {error}") from error
    if response.status != 200:
        raise ApiError(response.status, envelope if isinstance(envelope, dict) else {})
    if not isinstance(envelope, dict) or envelope.get("ok") is not True:
        raise CliError("API response is not a success envelope")
    return envelope


class SshForward:
    """Temporary `ssh -N -L` to the API target; closes only its own process."""

    def __init__(self, host: str, ssh_port: int, user: str, key: str | None,
                 known_hosts: str | None, host_key_alias: str | None):
        self.host = host
        self.ssh_port = ssh_port
        self.user = user
        self.key = key
        self.known_hosts = known_hosts
        self.host_key_alias = host_key_alias
        self.process: subprocess.Popen | None = None
        self.port = 0

    def __enter__(self) -> int:
        ssh = shutil.which("ssh")
        if not ssh:
            raise CliError("OpenSSH client is required")
        with socket.socket() as reservation:
            reservation.bind(("127.0.0.1", 0))
            self.port = reservation.getsockname()[1]
        command = [ssh, "-F", os.devnull, "-o", "BatchMode=yes", "-o", "IdentitiesOnly=yes",
                   "-o", "StrictHostKeyChecking=yes", "-o", "ExitOnForwardFailure=yes",
                   "-o", "ConnectTimeout=7"]
        known_hosts = self.known_hosts or str(Path.home() / ".ssh" / "known_hosts")
        command += ["-o", f"UserKnownHostsFile={known_hosts}"]
        if self.host_key_alias:
            command += ["-o", f"HostKeyAlias={self.host_key_alias}"]
        if self.key:
            command += ["-i", self.key]
        command += ["-p", str(self.ssh_port), "-N",
                    "-L", f"127.0.0.1:{self.port}:127.0.0.1:{API_TARGET}",
                    f"{self.user}@{self.host}"]
        self.process = subprocess.Popen(command, stdin=subprocess.DEVNULL,
                                        stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
                                        creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        deadline = time.monotonic() + 10
        while True:
            if self.process.poll() is not None:
                diagnostic = ""
                if self.process.stderr is not None:
                    diagnostic = self.process.stderr.read(2048).decode("utf-8", "replace").strip()
                message = f"SSH forward failed: {diagnostic or 'no route'}"
                transient = any(marker in message for marker in
                                ("Connection refused", "banner exchange", "Connection reset",
                                 "Connection closed", "broken pipe", "timed out"))
                raise (TransportError if transient else CliError)(message)
            try:
                with socket.create_connection(("127.0.0.1", self.port), timeout=0.2):
                    return self.port
            except OSError:
                if time.monotonic() >= deadline:
                    raise TransportError("SSH did not open the local forwarding port in time")
                time.sleep(0.1)

    def __exit__(self, *_: object) -> None:
        if self.process is None:
            return
        self.process.terminate()
        try:
            self.process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait(timeout=5)
        if self.process.stderr is not None:
            self.process.stderr.close()


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="adbsshctl", description="Control ADB SSH Tunnel over its JSON API")
    parser.add_argument("--host", help="phone address for the SSH forward")
    parser.add_argument("--ssh-port", type=int, default=DEFAULT_SSH_PORT)
    parser.add_argument("--user", default="adb")
    parser.add_argument("--key", help="SSH private key")
    parser.add_argument("--known-hosts", help="pinned known_hosts file")
    parser.add_argument("--host-key-alias", help="pinned HostKeyAlias")
    parser.add_argument("--token", default=os.environ.get("ADBSSH_API_TOKEN"))
    parser.add_argument("--local-port", type=int, default=0,
                        help="use an existing forwarded port instead of starting SSH")
    parser.add_argument("--json", action="store_true", help="print the raw API envelope")
    parser.add_argument("--timeout", type=float, default=30.0)
    parser.add_argument("--retries", type=int, default=4,
                        help="retry transport failures (tunnel restarts) before giving up")
    parser.add_argument("--retry-delay", type=float, default=3.0)
    sub = parser.add_subparsers(dest="command", required=True)

    sub.add_parser("status", help="full app status")
    sub.add_parser("vpn-status", help="minimal VPN, SSH and local ADB status")
    sub.add_parser("recovery-status", help="physical SSH when local ADB is unavailable")
    tunnel = sub.add_parser("tunnel", help="tunnel state")
    tunnel.add_argument("action", choices=("show", "on", "off"))

    networks = sub.add_parser("networks", help="network rules")
    net = networks.add_subparsers(dest="net_action", required=True)
    show = net.add_parser("show", help="rules and current entries")
    show.add_argument("--kind", choices=KINDS)
    set_ = net.add_parser("set", help="replace rules")
    set_.add_argument("--kind", choices=KINDS, required=True)
    set_.add_argument("--mode", choices=("allowlist", "denylist", "disabled"), required=True)
    set_.add_argument("--allow", action="append", default=[])
    set_.add_argument("--deny", action="append", default=[])
    for action in ("allow", "revoke"):
        one = net.add_parser(action, help=f"{action} one identity")
        one.add_argument("--kind", choices=KINDS, required=True)
        one.add_argument("--identity", required=True)

    keys = sub.add_parser("keys", help="trusted public keys")
    key = keys.add_subparsers(dest="key_action", required=True)
    key.add_parser("show", help="list keys")
    key_set = key.add_parser("set", help="replace keys from a file")
    key_set.add_argument("--file", required=True, help="file with public keys; - for stdin")

    usb = sub.add_parser("usb", help="USB debugging")
    usb.add_argument("action", choices=("show", "on", "off"))

    bluetooth = sub.add_parser("bluetooth", help="Bluetooth adapter and pairing")
    bluetooth.add_argument("action", choices=("show", "on", "off", "pair"))

    adb = sub.add_parser("adb-mode", help="ADB mode")
    adb.add_argument("action", choices=("show", "wireless", "root"))

    sub.add_parser("diagnostics", help="network diagnostics text")
    sub.add_parser("connection", help="connection parameters and host commands")

    language = sub.add_parser("language", help="application language")
    language.add_argument("action", choices=("show", "set"))
    language.add_argument("tag", nargs="?", choices=("system", "ru", "en"))
    return parser


def build_request(args: argparse.Namespace):
    """Returns (route name, method, path, payload) for the parsed CLI arguments."""
    if args.command == "vpn-status":
        return "vpn-status", *route("vpn-status"), None
    if args.command == "recovery-status":
        return "recovery-status", *route("recovery-status"), None
    if args.command == "status":
        return "status", "GET", "/v1/status", None
    if args.command == "tunnel":
        if args.action == "show":
            return "tunnel.show", "GET", "/v1/tunnel", None
        return "tunnel.set", "PUT", "/v1/tunnel", {"enabled": args.action == "on"}
    if args.command == "networks":
        if args.net_action == "show":
            if args.kind:
                return "networks.kind", "GET", f"/v1/networks/{args.kind}", None
            return "networks.show", "GET", "/v1/networks", None
        if args.net_action == "set":
            return ("networks.set", "PUT", f"/v1/networks/{args.kind}",
                    {"mode": args.mode, "allow": args.allow, "deny": args.deny})
        payload = {"identity": args.identity}
        name = "networks.allow" if args.net_action == "allow" else "networks.revoke"
        return name, "POST", f"/v1/networks/{args.kind}/{args.net_action}", payload
    if args.command == "keys":
        if args.key_action == "show":
            return "keys.show", "GET", "/v1/keys", None
        text = sys.stdin.read() if args.file == "-" else Path(args.file).read_text(encoding="utf-8")
        return "keys.set", "PUT", "/v1/keys", {"text": text}
    if args.command == "usb":
        if args.action == "show":
            return "usb.show", "GET", "/v1/usb", None
        return "usb.set", "PUT", "/v1/usb", {"enabled": args.action == "on"}
    if args.command == "bluetooth":
        if args.action == "show":
            return "bluetooth.show", "GET", "/v1/bluetooth", None
        if args.action == "pair":
            return "bluetooth.pair", "POST", "/v1/bluetooth/pairing", None
        return "bluetooth.set", "PUT", "/v1/bluetooth", {"enabled": args.action == "on"}
    if args.command == "adb-mode":
        if args.action == "show":
            return "adb.show", "GET", "/v1/adb-mode", None
        return "adb.set", "PUT", "/v1/adb-mode", {"root": args.action == "root"}
    if args.command == "diagnostics":
        return "diagnostics", "GET", "/v1/diagnostics", None
    if args.command == "connection":
        return "connection", "GET", "/v1/connection", None
    if args.command == "language":
        if args.action == "show":
            return "language.show", "GET", "/v1/language", None
        if not args.tag:
            raise CliError("language set needs a tag: system, ru or en")
        return "language.set", "PUT", "/v1/language", {"tag": args.tag}
    raise CliError("unknown command")


def print_result(envelope: dict, raw: bool) -> None:
    if raw:
        print(json.dumps(envelope, ensure_ascii=False, indent=2))
        return
    data = envelope.get("data")
    print(json.dumps(data, ensure_ascii=False, indent=2))


def main(argv: list[str] | None = None) -> int:
    # Windows consoles default to a legacy code page; API states contain arrows.
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except (AttributeError, ValueError):
            pass
    args = build_parser().parse_args(argv)
    attempts = max(1, args.retries + 1)
    try:
        _, method, path, payload = build_request(args)
    except CliError as error:
        print(str(error), file=sys.stderr)
        return 1
    for attempt in range(attempts):
        try:
            if args.local_port:
                envelope = request(args.local_port, method, path, args.token or "", payload, args.timeout)
            else:
                if not args.host:
                    raise CliError("--host is required unless --local-port is used")
                with SshForward(args.host, args.ssh_port, args.user, args.key,
                                args.known_hosts, args.host_key_alias) as port:
                    envelope = request(port, method, path, args.token or "", payload, args.timeout)
            print_result(envelope, args.json)
            return 0
        except ApiError as error:
            print(str(error), file=sys.stderr)
            return 2
        except CliError as error:
            if attempt + 1 < attempts and isinstance(error, TransportError):
                time.sleep(args.retry_delay)
                continue
            print(str(error), file=sys.stderr)
            return 1
    return 1


if __name__ == "__main__":
    sys.exit(main())

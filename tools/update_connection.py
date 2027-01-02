"""One update attempt: a fresh pinned SSH tunnel or an explicit live ADB transport."""

import base64
from contextlib import contextmanager
import hashlib
import os
from pathlib import Path
import re
import socket
import subprocess
import sys
import threading


_HIDDEN = getattr(subprocess, "CREATE_NO_WINDOW", 0)
_NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,252}")


def _text(config, field):
    value = config.get(field)
    if not isinstance(value, str) or not value or value != value.strip() or not value.isprintable():
        raise RuntimeError("configuration")
    return value


def _integer(value, upper):
    if type(value) is not int or not 1 <= value <= upper:
        raise RuntimeError("configuration")
    return value


def _profile(config, field):
    try:
        path = Path(_text(config, field)).expanduser().resolve(strict=True)
        if path.is_file() and path.stat().st_size and not re.search(r'["%$\r\n]', str(path)):
            return path.as_posix()
    except (ValueError, OSError, RuntimeError):
        pass
    raise RuntimeError("configuration")


def client_fingerprint(config: dict) -> str:
    """Derive the public key from the configured identity, never a stale .pub file."""
    if not isinstance(config, dict):
        raise RuntimeError("configuration")
    ssh = Path(_text(config, "ssh"))
    if not ssh.is_absolute():
        raise RuntimeError("configuration")
    keygen = ssh.with_name("ssh-keygen.exe" if ssh.suffix.lower() == ".exe" else "ssh-keygen")
    timeout = _integer(config.get("timeout", 30), 86400)
    try:
        result = subprocess.run([str(keygen), "-y", "-P", "", "-f", _profile(config, "key")],
                                stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                timeout=timeout, creationflags=_HIDDEN)
    except subprocess.TimeoutExpired:
        raise RuntimeError("timeout") from None
    except OSError:
        raise RuntimeError("configuration") from None
    fields = result.stdout.strip().split(maxsplit=2)
    if result.returncode or len(fields) < 2:
        raise RuntimeError("auth")
    try:
        blob = base64.b64decode(fields[1], validate=True)
    except ValueError:
        raise RuntimeError("auth") from None
    prefix = len(fields[0]).to_bytes(4, "big") + fields[0]
    if not blob.startswith(prefix) or len(blob) <= len(prefix):
        raise RuntimeError("auth")
    return "SHA256:" + base64.b64encode(hashlib.sha256(blob).digest()).decode("ascii").rstrip("=")


def _ssh(config, port, timeout):
    host, alias = _text(config, "host"), config.get("host_key_alias")
    if not _NAME.fullmatch(host) or (alias is not None and not _NAME.fullmatch(_text(config, "host_key_alias"))):
        raise RuntimeError("configuration")
    remote = _integer(config.get("ssh_port", 19191), 65535)
    key, pins = _profile(config, "key"), _profile(config, "known_hosts")
    options = ["BatchMode=yes", "IdentitiesOnly=yes", "IdentityAgent=none",
               "PreferredAuthentications=publickey", "StrictHostKeyChecking=yes",
               "GlobalKnownHostsFile=none", "UpdateHostKeys=no", "ExitOnForwardFailure=yes",
               f'IdentityFile="{key}"', f'UserKnownHostsFile="{pins}"', f"ConnectTimeout={timeout}"]
    if alias:
        options.append(f"HostKeyAlias={alias}")
    args = [_text(config, "ssh"), "-F", os.devnull, "-v", "-N"]
    for option in options:
        args.extend(["-o", option])
    return args + ["-p", str(remote), "-L", f"127.0.0.1:{port}:127.0.0.1:5555", f"adb@{host}"]


def _failure(message):
    text = message.lower()
    if any(s in text for s in ("host key", "host identification", "known_hosts", "hostkey")):
        return "host_key"
    if any(s in text for s in ("permission denied", "unauthorized", "authentication failed",
                               "failed to authenticate", "load key")):
        return "auth"
    if "timed out" in text:
        return "timeout"
    if any(s in text for s in ("connection refused", "connection reset", "connection closed",
                               "no route to host", "network is unreachable", "device offline",
                               "no devices/emulators", "transport error", "error: closed",
                               "actively refused", "connection aborted", "broken pipe")) or (
            "device" in text and "not found" in text):
        return "unreachable"
    return "command"


@contextmanager
def _tunnel(args, timeout, expected):
    ready = threading.Event()
    error = None
    authenticated = False

    def drain():
        nonlocal error, authenticated
        accepted = expected is None
        # OpenSSH logs this after authentication AND binding with ExitOnForwardFailure.
        # A successful TCP probe alone could belong to a racing local listener.
        for line in proc.stderr:
            if expected and line.startswith(b"debug1: Server accepts key:"):
                match = re.search(rb" (SHA256:[A-Za-z0-9+/]{43})(?: explicit)?$", line.rstrip())
                if not match or match[1] != expected:
                    error = "auth"
                    ready.set()
                else:
                    accepted = True
            elif line.startswith(b"debug1: Entering interactive session."):
                if not accepted:
                    error = "auth"
                authenticated = True
                ready.set()
            elif not line.startswith(b"debug") and error not in ("auth", "host_key"):
                category = _failure(line.decode("utf-8", "replace"))
                if category != "command":
                    error = category
        ready.set()

    try:
        proc = subprocess.Popen(args, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                                stderr=subprocess.PIPE, creationflags=_HIDDEN)
    except OSError:
        raise RuntimeError("configuration") from None
    try:
        reader = threading.Thread(target=drain, daemon=True)
        reader.start()
        if not ready.wait(timeout):
            raise RuntimeError(error or "timeout")
        if not authenticated or error or proc.poll() is not None:
            raise RuntimeError(error or "configuration")
        yield proc
    finally:
        if proc.poll() is None:
            proc.terminate()
        try:
            proc.wait(timeout=2)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()
        if reader.ident is not None:
            reader.join()
        proc.stderr.close()


def _port():
    try:
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            return sock.getsockname()[1]
    except OSError:
        raise RuntimeError("configuration") from None


class _Connection:
    def __init__(self, config, backup):
        self.adb = _text(config, "adb")
        self.timeout = _integer(config.get("timeout", 30), 86400)
        self.expected = [_text(config, "serial"), _text(config, "model"), "0"]
        if not _NAME.fullmatch(self.expected[0]) or self.expected[0].lower() == "unknown":
            raise RuntimeError("configuration")
        self.transport = "direct" if backup else "ssh"
        self.target = None
        self.proc = None

    def _run(self, *args):
        try:
            result = subprocess.run([self.adb, *args], timeout=self.timeout, stdin=subprocess.DEVNULL,
                                    capture_output=True, encoding="utf-8", errors="replace",
                                    creationflags=_HIDDEN)
        except subprocess.TimeoutExpired:
            raise RuntimeError("timeout") from None
        except (OSError, ValueError):
            raise RuntimeError("configuration") from None
        if result.returncode:
            raise RuntimeError(_failure(result.stderr))
        return result.stdout

    def _devices(self):
        rows = []
        for line in self._run("devices", "-l").splitlines():
            fields = line.split()
            if len(fields) >= 2 and not line.startswith("List of devices attached"):
                match = re.search(r"\btransport_id:([1-9][0-9]*)\s*$", line)
                rows.append((fields[0], fields[1], "@" + match[1] if match else None))
        return rows

    def _targeted(self, *args):
        if not self.target or (self.proc and self.proc.poll() is not None):
            raise RuntimeError("unreachable")
        return self._run("-t", self.target[1:], *args)

    def shell(self, cmd: str) -> str:
        return self._targeted("shell", "-T", "-n", cmd)

    def pull(self, remote: str, local: Path) -> None:
        if not remote.startswith("/"):
            raise RuntimeError("configuration")
        self._targeted("pull", remote, str(local.absolute()))

    def check(self) -> None:
        actual = self.shell("getprop ro.serialno && getprop ro.product.model && am get-current-user")
        if actual.splitlines() != self.expected:
            raise RuntimeError("identity")

    @contextmanager
    def _attach(self, endpoint):
        before = self._devices()
        if any(name == endpoint for name, _, _ in before):
            raise RuntimeError("port_conflict")
        response = self._run("connect", endpoint).strip()
        if response != f"connected to {endpoint}":
            raise RuntimeError(_failure(response))
        matches = [row for row in self._devices() if row[0] == endpoint]
        if len(matches) != 1 or not matches[0][2] or any(row[2] == matches[0][2] for row in before):
            raise RuntimeError("identity")
        _, state, self.target = matches[0]
        try:
            _online(state)
            yield
        finally:
            # Never disconnect a replacement transport or use unqualified disconnect.
            pending = sys.exc_info()[0]
            try:
                if [row[2] for row in self._devices() if row[0] == endpoint] == [self.target]:
                    self._run("disconnect", endpoint)
            except RuntimeError:
                # A cleanup timeout must not turn a trust failure into a retry.
                if pending is None:
                    raise


def _online(state):
    if state != "device":
        raise RuntimeError("unreachable" if state == "offline" else "auth")


@contextmanager
def connection(config: dict, backup: bool = False):
    """Check identity on entry; repeat check() before commit and on fresh reconnect."""
    if not isinstance(config, dict) or type(backup) is not bool:
        raise RuntimeError("configuration")
    client = _Connection(config, backup)
    try:
        if backup:
            client.target = "@" + str(_integer(config.get("backup_id"), 2**64 - 1))
            matches = [row for row in client._devices() if row[2] == client.target]
            if len(matches) != 1:
                raise RuntimeError("identity")
            name, state, _ = matches[0]
            serial = client.expected[0]
            mdns = re.fullmatch(r"adb-" + re.escape(serial) + r"-[A-Za-z0-9_-]+\._adb-tls-connect\._tcp\.?", name)
            if name != serial and not mdns:
                raise RuntimeError("configuration")
            _online(state)
            client.check()
            yield client
        else:
            port = _port()
            args = _ssh(config, port, client.timeout)
            expected = None
            if "expected_client" in config:
                fingerprint = _text(config, "expected_client")
                if not re.fullmatch(r"SHA256:[A-Za-z0-9+/]{43}", fingerprint):
                    raise RuntimeError("configuration")
                expected = fingerprint.encode("ascii")
            with _tunnel(args, client.timeout, expected) as client.proc:
                with client._attach(f"127.0.0.1:{port}"):
                    client.check()
                    yield client
    finally:
        client.target = None

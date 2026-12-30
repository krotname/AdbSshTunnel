"""One bounded diagnostic against one explicitly trusted lab device."""

import argparse
import base64
import hashlib
import ipaddress
import json
import os
from pathlib import Path
import re
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
from contextlib import contextmanager


LOOPBACK = "127.0.0.1"
TLS = "_adb-tls-connect._tcp"


class Failure(Exception):
    """A fixed, non-sensitive error code. Stop unless explicitly transient."""


class Transient(Failure):
    pass


class TimedOut(Transient):
    pass


def address(value):
    try:
        ip = ipaddress.IPv4Address(value)
    except ValueError:
        raise Failure("invalid-address") from None
    if (ip.is_loopback or ip.is_multicast or ip.is_unspecified or ip.is_reserved
            or int(ip) >> 24 == 0):
        raise Failure("invalid-address")
    return str(ip)


def pin(options):
    # Snapshot one public host key; never import trust from the network.
    rows = options.known_hosts.read_text(encoding="utf-8").splitlines()
    if len(rows) != 1:
        raise Failure("single-host-key-required")
    fields = rows[0].split()
    if len(fields) < 3 or not re.fullmatch(r"[A-Za-z0-9_.-]+", fields[0]):
        raise Failure("invalid-host-alias")
    alias, kind, data = fields[:3]
    if kind not in ("ssh-ed25519", "ssh-rsa", "ecdsa-sha2-nistp256",
                    "ecdsa-sha2-nistp384", "ecdsa-sha2-nistp521"):
        raise Failure("unsupported-host-key")
    try:
        public = base64.b64decode(data, validate=True)
    except ValueError:
        raise Failure("invalid-host-key") from None
    digest = base64.b64encode(hashlib.sha256(public).digest()).decode().rstrip("=")
    if options.fingerprint != "SHA256:" + digest:
        raise Failure("pin-mismatch")
    return alias, f"{alias} {kind} {data}\n"


def ssh_args(options, alias, host):
    settings = [
        "BatchMode=yes", "PreferredAuthentications=publickey", "IdentitiesOnly=yes",
        "IdentityAgent=none", "StrictHostKeyChecking=yes", "UpdateHostKeys=no",
        "CheckHostIP=no", "VerifyHostKeyDNS=no", "GlobalKnownHostsFile=none",
        "UserKnownHostsFile=known_hosts", f"HostKeyAlias={alias}",
        "ProxyCommand=none", "ControlMaster=no", "ControlPath=none",
        "PermitLocalCommand=no", "ConnectionAttempts=1", "ConnectTimeout=4",
    ]
    return ["-F", "none", "-T", *("-o" + s for s in settings),
            "-i", str(options.identity), "-l", options.user, "-p", str(options.ssh_port),
            "-W", f"{LOOPBACK}:{options.remote_port}", host]


def transport_error(message):
    lower = message.lower()
    if any(s in lower for s in ("permission denied", "unauthorized", "authentication",
                                "host key", "identification has changed", "denied")):
        return Failure("trust-or-access-refused")
    if "timed out" in lower or "timeout" in lower:
        return TimedOut("timeout")
    if any(s in lower for s in ("connection refused", "connection reset", "offline",
                                "connection closed", "broken pipe", "no route to host",
                                "not found: transport", "network is unreachable")):
        return Transient("transport-lost")
    return Failure("unexpected-command-failure")


def relay(listener, ssh, traffic):
    """One TCP connection, no SSH listener hand-off or reusable socket."""
    def send_to_ssh(client):
        try:
            while ssh.poll() is None:
                try:
                    block = client.recv(65536)
                except socket.timeout:
                    continue
                if not block:
                    break
                ssh.stdin.write(block)
                ssh.stdin.flush()
        except OSError:
            pass
        finally:
            try:
                ssh.stdin.close()
            except OSError:
                pass

    listener.settimeout(0.1)
    while ssh.poll() is None:
        try:
            client, _ = listener.accept()
            break
        except socket.timeout:
            continue
    else:
        return
    with client:
        client.settimeout(1)
        sender = threading.Thread(target=send_to_ssh, args=(client,))
        sender.start()
        try:
            while block := ssh.stdout.read1(65536):
                traffic.set()
                client.sendall(block)
        except OSError:
            pass
        finally:
            try:
                client.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
            sender.join()


@contextmanager
def forward(listener, command, directory):
    with subprocess.Popen(command, cwd=directory, stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE) as ssh:
        traffic = threading.Event()
        pump = threading.Thread(target=relay, args=(listener, ssh, traffic))
        errors = bytearray()

        def drain():
            while chunk := ssh.stderr.read1(4096):
                errors.extend(chunk[:8192 - len(errors)])

        reader = threading.Thread(target=drain)
        reader.start()
        pump.start()
        try:
            yield traffic
        except Failure as error:
            if not traffic.is_set():
                try:
                    ssh.wait(timeout=0.25)
                except subprocess.TimeoutExpired:
                    pass
                if ssh.returncode:
                    reader.join()
                    raise transport_error(errors.decode(errors="replace")) from error
            raise
        finally:
            if ssh.poll() is None:
                ssh.kill()
            ssh.wait()
            pump.join()
            reader.join()


@contextmanager
def bound(port):
    with socket.socket() as listener:
        if hasattr(socket, "SO_EXCLUSIVEADDRUSE"):
            listener.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        try:
            listener.bind((LOOPBACK, port))
            listener.listen(1)
        except OSError:
            raise Failure("local-port-unavailable") from None
        yield listener


def selected_service(rows, name):
    found = []
    for row in rows.splitlines():
        parts = row.split()
        if len(parts) < 2 or parts[0] != name or parts[1].removesuffix(".") != TLS:
            continue
        if len(parts) != 3:
            raise Failure("invalid-service")
        host, _, port = parts[2].rpartition(":")
        if not re.fullmatch(r"[1-9][0-9]{0,4}", port) or int(port) > 65535:
            raise Failure("invalid-service")
        found.append((address(host), parts[2]))
    if len(found) != 1:
        raise Failure("service-not-unique" if found else "service-absent")
    return found[0]


def transport(devices, names):
    if not devices.startswith("List of devices attached"):
        raise Failure("invalid-device-list")
    rows = (line.split() for line in devices.splitlines())
    matches = [row for row in rows if row and row[0] in names]
    if not matches:
        return None
    if len(matches) != 1 or len(matches[0]) < 2:
        raise Failure("ambiguous-transport")
    row = matches[0]
    ids = [s[13:] for s in row if s.startswith("transport_id:")]
    if len(ids) != 1 or not re.fullmatch(r"[1-9][0-9]*", ids[0]):
        raise Failure("missing-transport-id")
    return row[1], ids[0]


def check_server(port):
    # Refuse an absent or incompatible SDK server instead of starting/replacing one.
    try:
        with socket.create_connection((LOOPBACK, port), timeout=1) as sock:
            sock.sendall(b"000chost:version")
            with sock.makefile("rb") as stream:
                return stream.read(12)
    except OSError:
        raise Failure("adb-server-unavailable") from None


class Diagnostic:
    def __init__(self, options, adb, ssh):
        self.options = options
        self.adb_cli = adb
        self.ssh_cli = ssh
        self.deadline = time.monotonic() + options.seconds
        self.env = {k: v for k, v in os.environ.items()
                    if not k.startswith(("ADB_", "ANDROID_ADB_")) and k != "ANDROID_SERIAL"}
        self.version = None

    def adb(self, *args, cleanup=False):
        timeout = 2 if cleanup else min(6, self.deadline - time.monotonic())
        if timeout <= 0:
            raise Failure("budget-exhausted")
        port = self.options.adb_server_port
        if self.version != check_server(port):
            raise Failure("adb-server-version-mismatch")
        try:
            result = subprocess.run([*self.adb_cli, "-H", LOOPBACK, "-P", str(port), *args],
                                    stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                                    stderr=subprocess.PIPE, env=self.env, timeout=timeout)
        except subprocess.TimeoutExpired:
            raise TimedOut("adb-timeout") from None
        if result.returncode:
            raise transport_error((result.stderr + result.stdout).decode(errors="replace"))
        return result.stdout.decode("utf-8", errors="replace").strip()

    def verify(self, record):
        if not record or record[0] == "offline":
            raise Transient("transport-lost")
        if record[0] != "device":
            raise Failure("adb-not-authorized")
        output = self.adb("-t", record[1], "shell", "getprop ro.serialno; getprop ro.product.model")
        if output.splitlines() != [self.options.serial, self.options.model]:
            raise Failure("identity-mismatch")

    def primary(self, host, alias, directory):
        with bound(self.options.local_port) as listener:
            port = listener.getsockname()[1]
            endpoint = f"{LOOPBACK}:{port}"
            if transport(self.adb("devices", "-l"), {endpoint, f"localhost:{port}"}):
                raise Failure("existing-transport")
            command = [*self.ssh_cli, *ssh_args(self.options, alias, host)]
            with forward(listener, command, directory) as traffic:
                reply = self.adb("connect", endpoint)
                if reply != f"connected to {endpoint}":
                    raise transport_error(reply)
                if not traffic.is_set():
                    raise Failure("unverified-forward")
                record = transport(self.adb("devices", "-l"), {endpoint})
                try:
                    self.verify(record)
                finally:
                    if record:
                        try:
                            current = transport(self.adb("devices", "-l", cleanup=True), {endpoint})
                            if current and current[1] != record[1]:
                                raise Failure("transport-changed")
                            if current:
                                result = self.adb("disconnect", endpoint, cleanup=True)
                                if not result.startswith("disconnected"):
                                    raise Failure("cleanup-not-confirmed")
                        except Transient:
                            raise Failure("cleanup-not-confirmed") from None

    def reserve(self):
        # An mDNS announcement alone is not a credential. Reuse an authenticated
        # transport; never initiate a direct connection to an advertised endpoint.
        name = self.options.service
        host, endpoint = selected_service(self.adb("mdns", "services"), name)
        service = f"{name}.{TLS}"
        active = transport(self.adb("devices", "-l"), {service, service + ".", endpoint})
        if not active:
            raise Failure("paired-transport-unavailable")
        self.verify(active)
        return host

    def run(self):
        alias, line = pin(self.options)
        version = subprocess.run([*self.adb_cli, "version"], env=self.env, timeout=3,
                                 stdin=subprocess.DEVNULL, capture_output=True)
        match = re.search(rb"Android Debug Bridge version 1\.0\.(\d{1,4})\b", version.stdout)
        if version.returncode or not match:
            raise Failure("unsupported-adb")
        self.version = b"OKAY0004%04x" % int(match[1])
        host = address(self.options.host)
        with tempfile.TemporaryDirectory() as directory:
            Path(directory, "known_hosts").write_text(line, encoding="ascii")
            for attempt in range(1, self.options.attempts + 1):
                try:
                    self.primary(host, alias, directory)
                    return {"status": "ok" if attempt == 1 else "recovered", "attempts": attempt}
                except Transient as error:
                    if isinstance(error, TimedOut) and self.options.service:
                        host = self.reserve()
                        if attempt == self.options.attempts:
                            return {"status": "reserve-only", "attempts": attempt}
                    if attempt == self.options.attempts:
                        raise
                    time.sleep(0.2 * attempt)


def parse(argv):
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    for name in ("host", "user", "serial", "model", "fingerprint"):
        parser.add_argument("--" + name, required=True)
    for name in ("known-hosts", "identity"):
        parser.add_argument("--" + name, type=Path, required=True)
    for name in ("ssh-port", "remote-port"):
        parser.add_argument("--" + name, type=int, required=True)
    parser.add_argument("--local-port", type=int, default=0)
    parser.add_argument("--adb-server-port", type=int, default=5037)
    parser.add_argument("--service", help="exact paired TLS connect instance (no suffix)")
    parser.add_argument("--attempts", type=int, default=1, choices=(1, 2, 3))
    parser.add_argument("--seconds", type=int, default=20)
    options = parser.parse_args(argv)
    if not all(0 < port <= 65535 for port in (options.ssh_port, options.remote_port,
                                             options.adb_server_port)):
        raise Failure("invalid-port")
    if options.local_port == options.adb_server_port or (
            options.local_port and not 1024 <= options.local_port <= 65535):
        raise Failure("invalid-local-port")
    if not 5 <= options.seconds <= 45:
        raise Failure("invalid-budget")
    if not re.fullmatch(r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}", options.user):
        raise Failure("invalid-user")
    if options.service is not None and not re.fullmatch(r"[A-Za-z0-9_-]{1,63}", options.service):
        raise Failure("invalid-service")
    for field in (options.model, options.serial):
        if not field.strip() or not field.isprintable() or field.strip() != field:
            raise Failure("invalid-identity")
    options.identity = options.identity.resolve(strict=True)
    if not options.identity.is_file() or any(c in str(options.identity) for c in "%$\r\n"):
        raise Failure("invalid-identity-file")
    return options


def main(argv=None):
    try:
        options = parse(argv)
        adb, ssh = shutil.which("adb"), shutil.which("ssh")
        if not adb or not ssh:
            raise Failure("missing-executable")
        outcome = Diagnostic(options, [str(Path(adb).resolve())], [str(Path(ssh).resolve())]).run()
    except Failure as error:
        outcome = {"status": "failed", "reason": str(error)}
    except (OSError, subprocess.SubprocessError, UnicodeError):
        outcome = {"status": "failed", "reason": "local-tool-error"}
    except KeyboardInterrupt:
        outcome = {"status": "interrupted"}
    print(json.dumps(outcome, sort_keys=True))
    return {"ok": 0, "recovered": 0, "reserve-only": 3, "interrupted": 130}.get(outcome["status"], 2)


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, signal.default_int_handler)
    sys.exit(main())

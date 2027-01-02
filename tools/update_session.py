"""One approved update via an existing system ADB transport. No connections or retries.

The caller owns authorization, release and recovery checks, and the operation lock.
on_event must persist each transition synchronously or raise to veto commit.
"""
from __future__ import annotations

import base64
import hashlib
import os
from pathlib import Path
import re
import stat
import subprocess
from typing import Callable


class _Failure(Exception):
    pass


def _snapshot(apk: Path, sha256: str, size: int) -> bytes:
    if (type(size) is not int or not 0 < size <= 256 * 1024 * 1024
            or not re.fullmatch(r"[0-9a-fA-F]{64}", sha256)):
        raise _Failure("invalid_artifact")
    # Hash and send the same immutable object, never a reopened pathname.
    with apk.open("rb") as stream:
        info = os.fstat(stream.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_size != size:
            raise _Failure("apk_size_mismatch")
        data = stream.read(size + 1)
    if len(data) != size or hashlib.sha256(data).hexdigest() != sha256.lower():
        raise _Failure("apk_digest_mismatch")
    return data


def _transport(adb: str, target: str) -> str:
    if target.startswith("@"):
        value = target[1:]
    else:
        listing = subprocess.run([adb, "devices", "-l"], capture_output=True, timeout=10)
        rows = [line.split() for line in listing.stdout.decode("utf-8").splitlines()]
        matches = [row for row in rows if row[:1] == [target]]
        if listing.returncode or len(matches) != 1 or matches[0][1:2] != ["device"]:
            raise _Failure("transport_unavailable")
        fields = [f for f in matches[0][2:] if f.startswith("transport_id:")]
        if len(fields) != 1:
            raise _Failure("ambiguous_transport")
        value = fields[0].split(":")[1] if fields[0].count(":") == 1 else ""
    if not re.fullmatch(r"[1-9][0-9]{0,18}", value):
        raise _Failure("invalid_transport")
    return value


def install(adb: str, target: str, apk: Path, sha256: str, size: int, serial: str,
            model: str, user: int, on_event: Callable[[str, int], None]) -> dict:
    """Stage a verified APK. Zero means no session ID was confirmed."""
    session = 0
    committing = False

    def result(status, reason):
        return {"status": status, "reason": reason, "session_id": session}

    def shell(*args, data=None, timeout=10):
        command = [adb, "-t", transport, "shell", "-T"]
        if data is None:
            command.append("-n")
        return subprocess.run([*command, *args], input=data, capture_output=True, timeout=timeout)

    def checked(*args, data=None, timeout=10):
        reply = shell(*args, data=data, timeout=timeout)
        if reply.returncode or reply.stderr.strip():
            raise _Failure("adb_or_package_manager_failed")
        return reply.stdout.decode("utf-8").strip()

    def verify():
        for args, expected, reason in (
            (("id", "-u"), "2000", "not_system_shell"),
            (("getprop", "ro.serialno"), serial, "serial_mismatch"),
            (("getprop", "ro.product.model"), model, "model_mismatch"),
            (("am", "get-current-user"), "0", "user_mismatch"),
        ):
            if checked(*args) != expected:
                raise _Failure(reason)
        path = checked("cmd", "package", "path", "android")
        if not re.fullmatch(r"package:/[^\r\n]+/framework-res\.apk", path):
            raise _Failure("system_package_manager_unavailable")

    try:
        if (type(user) is not int or user != 0 or not serial.strip() or not model.strip()
                or not target.strip() or not callable(on_event)):
            raise _Failure("invalid_target")
        payload = _snapshot(apk, sha256, size)
        transport = _transport(adb, target)
        verify()
        created = checked("pm", "install-create", "-r", "--user", "0", "-S", str(size))
        match = re.fullmatch(r"Success: created install session \[([1-9][0-9]{0,9})\]", created)
        if not match or int(match[1]) > 2147483647:
            raise _Failure("unconfirmed_session")
        session = int(match[1])
        on_event("CREATED", session)
        verify()
        # Windows adb shell can treat a raw Ctrl-Z as EOF. Decode into an
        # unlinked file and verify its actual digest before feeding PackageInstaller.
        script = (
            'umask 077; f=$(mktemp /data/local/tmp/adbssh.XXXXXXXX) || exit 1; '
            'exec 3>"$f" 4<"$f" 5<"$f"; rm "$f" || exit 1; '
            'base64 -d >&3 || exit 1; exec 3>&-; sum=$(sha256sum <&4) || exit 1; '
            f'[ "${{sum%% *}}" = "{sha256.lower()}" ] || exit 1; '
            f'pm install-write -S {size} {session} base.apk - <&5'
        )
        written = checked(script, data=base64.b64encode(payload), timeout=180)
        if written != f"Success: streamed {size} bytes":
            raise _Failure("unconfirmed_write")
        on_event("STAGED", session)
        verify()
        on_event("INSTALLING", session)
        committing = True
        reply = shell("pm", "install-commit", str(session), timeout=180)
        if not reply.returncode and reply.stdout.strip() == b"Success":
            return result("RECONNECTING", "commit_accepted")
        message = reply.stdout.strip() or reply.stderr.strip()
        if message in (b"STATUS_PENDING_USER_ACTION", b"Pending user action"):
            return result("NEEDS_USER_ACTION", "confirm_on_device")
        if re.fullmatch(rb"Failure \[.*\]", message):
            if b"STATUS_PENDING_USER_ACTION" in message:
                return result("NEEDS_USER_ACTION", "confirm_on_device")
            return result("FAILED", "commit_rejected")
        return result("RECONNECTING", "commit_unknown")
    except _Failure as exc:
        return result("FAILED", str(exc))
    except (Exception, KeyboardInterrupt):
        # Never copy transport diagnostics or callback exception text to the journal.
        if committing:
            return result("RECONNECTING", "commit_unknown")
        return result("FAILED", "interrupted_before_commit")
    finally:
        if session and not committing:
            try:
                verify()
                shell("pm", "install-abandon", str(session))
            except (Exception, KeyboardInterrupt):
                # The original transport may have disappeared; never seek another one.
                pass

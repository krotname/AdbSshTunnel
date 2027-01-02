#!/usr/bin/env python3
"""Operator-approved update of the Android tunnel. No automatic pairing or fallback."""
from __future__ import annotations

import argparse
import contextlib
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import sys
import tempfile
import time

from update_artifact import verify_update
from update_connection import client_fingerprint, connection
from update_session import install

PACKAGE = "name.krot.adbsshtunnel"
SERVICE = PACKAGE + "/com.hardbacknutter.sshd.SshdService"
PENDING = {"PREPARING", "CREATED", "STAGED", "INSTALLING", "RECONNECTING",
           "NEEDS_USER_ACTION", "INSTALLED_NOT_REACHABLE", "UNKNOWN"}
TERMINAL = {"ALREADY_CURRENT", "VERIFIED", "INSTALLED_DISABLED"}


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def fingerprint(*parts):
    return hashlib.sha256(json.dumps(parts, separators=(",", ":"), sort_keys=True).encode()).hexdigest()


def digest(path):
    with Path(path).open("rb") as src:
        return hashlib.file_digest(src, "sha256").hexdigest()


def reason_of(error):
    reason = str(error)
    return reason if re.fullmatch(r"[a-z_]{2,48}", reason) else "local_error"


class Journal:
    def __init__(self, folder, serial):
        self.folder = Path(folder)
        self.name = fingerprint(PACKAGE, serial, 0)
        self.path = self.folder / (self.name + ".json")

    @contextlib.contextmanager
    def lock(self):
        self.folder.mkdir(parents=True, exist_ok=True, mode=0o700)
        require(not self.folder.is_symlink(), "unsafe_state_directory")
        with (self.folder / (self.name + ".lock")).open("a+b") as f:
            try:
                if os.name == "nt":
                    import msvcrt
                    if f.tell() == 0:
                        f.write(b"0")
                        f.flush()
                    f.seek(0)
                    msvcrt.locking(f.fileno(), msvcrt.LK_NBLCK, 1)
                else:
                    import fcntl
                    fcntl.flock(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except OSError:
                raise ValueError("update_busy") from None
            yield

    def load(self):
        if not self.path.exists():
            return {}
        row = json.loads(self.path.read_text(encoding="utf8"))
        require(isinstance(row, dict) and row.get("device") == self.name
                and row.get("status") in PENDING | TERMINAL | {"FAILED"}, "invalid_journal")
        return row

    def save(self, row):
        row.update(device=self.name, updated=int(time.time()))
        fd, tmp = tempfile.mkstemp(dir=self.folder, prefix=".update-")
        try:
            with os.fdopen(fd, "w", encoding="utf8") as f:
                json.dump(row, f, sort_keys=True)
                f.flush()
                os.fsync(f.fileno())
            os.replace(tmp, self.path)
            if os.name == "posix":
                directory = os.open(self.folder, os.O_RDONLY | os.O_DIRECTORY)
                try:
                    os.fsync(directory)
                finally:
                    os.close(directory)
        finally:
            Path(tmp).unlink(missing_ok=True)


def package_state(link):
    link.check()
    path = link.shell("pm path --user 0 " + PACKAGE).strip()
    require(re.fullmatch(r"package:/data/app/[A-Za-z0-9_./~+=-]+/base[.]apk", path)
            and ".." not in path, "missing_or_split_package")
    path = path[8:]
    info = link.shell("dumpsys package " + PACKAGE)
    code = re.search(r"(?m)^\s*versionCode=(\d+)\b", info)
    version = re.search(r"(?m)^\s*versionName=([0-9]+[.][0-9]+[.][0-9]+)\s*$", info)
    uid = re.search(r"(?m)^\s*(?:userId|appId)=(\d+)\b", info)
    require(code and version and uid, "unknown_package")
    h = link.shell("sha256sum " + path).split()
    require(len(h) == 2 and re.fullmatch(r"[0-9a-f]{64}", h[0]) and h[1] == path, "installed_digest")
    return dict(path=path, uid=int(uid[1]), sha256=h[0], code=int(code[1]), version=version[1])


def service_state(link):
    text = link.shell("dumpsys activity service " + SERVICE)
    flags = re.findall(r"(?m)^[ \t]*ssh_enabled=(true|false) (?:root_mode=(true|false)|adb_mode=wireless)[ \t]*$", text)
    if len(flags) != 1:
        return "unknown"
    enabled, root = flags[0]
    if enabled == "false":
        return "disabled"
    return "root" if root == "true" else "wireless"


def device_profile(link, config, release, state, mode):
    build = link.shell("getprop ro.build.fingerprint").strip()
    require(build and mode in ("root", "wireless"), "unconfirmed_running_mode")
    return fingerprint(config["serial"], config["model"], state["uid"], build, mode,
                       release["flavor"], release["certificate_sha256"], digest(config["known_hosts"]),
                       identity_pin(config), 2)


def rescue(link, cfg):
    # An already authorized USB or platform TLS path, never another app SSH forward.
    link.check()
    tid = int(link.target.removeprefix("@"))
    import subprocess
    try:
        p = subprocess.run([cfg["adb"], "devices", "-l"], timeout=8, capture_output=True, text=True, check=True)
    except (OSError, subprocess.SubprocessError, UnicodeError):
        raise RuntimeError("invalid_rescue") from None
    entries = [s.split() for s in p.stdout.splitlines() if "transport_id:" + str(tid) in s.split()]
    require(len(entries) == 1 and entries[0][1] == "device", "invalid_rescue")
    endpoint = entries[0][0]
    if endpoint == cfg["serial"]:
        require(re.search(r"(?m)^\s*connected=true\s*$", link.shell("dumpsys usb")), "usb_required")
        return "usb"
    require(endpoint.startswith("adb-" + cfg["serial"] + "-") and "_adb-tls-connect._tcp" in endpoint
            and link.shell("settings get global adb_wifi_enabled").strip() == "1", "invalid_rescue")
    return "platform_tls"


def source_mode(link):
    mode = service_state(link)
    if mode != "unknown" or link.transport != "direct":
        return mode
    uri = "content call --user 0 --uri content://" + PACKAGE + ".agent_state --method "
    if link.shell(uri + "get_enabled").strip() != "Result: Bundle[{enabled=true}]":
        return "unknown"
    answer = link.shell(uri + "get_wireless").strip()
    return {"Result: Bundle[{wireless=true}]": "wireless",
            "Result: Bundle[{wireless=false}]": "root"}.get(answer, "unknown")


def check_ready(link, cfg):
    state = package_state(link)
    mode = source_mode(link)
    require(link.shell("getprop ro.adb.secure").strip() == "1", "secure_adb_required")
    sdk = int(link.shell("getprop ro.build.version.sdk").strip())
    abis = link.shell("getprop ro.product.cpu.abilist").strip().split(",")
    with tempfile.TemporaryDirectory() as tmp:
        old = Path(tmp) / "base.apk"
        link.pull(state["path"], old)
        require(digest(old) == state["sha256"], "installed_changed")
        release = verify_update(old, Path(cfg["apk"]), Path(cfg["manifest"]), sdk=sdk, abis=abis,
                                aapt=cfg["aapt"], apksigner=cfg["apksigner"], flavor=cfg["flavor"])
    require(state["code"] == release["before_code"] and state["version"] == release["before_version"],
            "package_changed")
    if not release["current"]:
        free = link.shell("df -k /data").splitlines()[-1].split()
        require(len(free) >= 5 and free[3].isdecimal() and int(free[3])*1024 >= 3*release["bytes"] + 16*1024*1024,
                "insufficient_space")
    return state, mode, release


def confirmed(link, record):
    current = package_state(link)
    require(current["uid"] == record["uid"], "uid_changed")
    if current["sha256"] == record["previous_sha256"]:
        return False
    require(all(current[k] == record[k] for k in ("sha256", "code", "version")), "unexpected_package")
    return True


def identity_pin(cfg):
    return fingerprint(cfg["serial"], cfg["model"], cfg.get("host_key_alias") or cfg["host"],
                       digest(cfg["known_hosts"]), client_fingerprint(cfg), cfg.get("ssh_port", 19191))


def pinned(cfg):
    return dict(cfg, expected_client=client_fingerprint(cfg))


def owner_disabled(link):
    reply = link.shell("content call --user 0 --uri content://" + PACKAGE +
                       ".agent_state --method get_enabled")
    return reply.strip() == "Result: Bundle[{enabled=false}]"


def output(row):
    return {k: row[k] for k in ("operation", "status", "reason", "before_version", "version",
            "code", "sha256", "flavor", "session_id", "elapsed_ms", "installed_version",
            "ssh_verified", "backup") if k in row}


def finish(journal, cfg, row):
    # Reconciliation never creates another installer session. A missing SSH
    # connection cannot by itself tell us whether the OS replaced the APK.
    cfg = pinned(cfg)
    require(row["pin"] == identity_pin(cfg), "profile_changed")
    if row["status"] in {"PREPARING", "CREATED", "STAGED"}:
        # The durable INSTALLING barrier was never crossed. A stale numeric
        # id is not proof of ownership: leave orphan cleanup to Android.
        with connection(cfg, backup=bool(cfg.get("backup_id"))) as link:
            if link.transport == "direct":
                rescue(link, cfg)
            link.check()
            require(not confirmed(link, row), "unexpected_package")
            require(row["pin"] == identity_pin(cfg), "profile_changed")
            row.update(status="FAILED", reason="interrupted_before_commit")
            journal.save(row)
            return output(row)
    started = time.monotonic()
    deadline = started + cfg["wait"]
    installed = row.get("installed_version") == row["version"]
    reason = "unreachable"
    row["ssh_verified"] = False
    while True:
        try:
            with connection(cfg) as fresh:
                fresh.check()
                require(fresh.transport == "ssh", "fresh_ssh_required")
                if confirmed(fresh, row):
                    installed = True
                    row["installed_version"] = row["version"]
                    mode = service_state(fresh)
                    if mode == row["mode"] and fresh.shell("id -u").strip() == "2000":
                        fresh.check()
                        require(row["pin"] == identity_pin(cfg), "profile_changed")
                        row.update(status="VERIFIED", reason="fresh_ssh_adb", ssh_verified=True,
                                   elapsed_ms=round(1000 * (time.monotonic() - started)))
                        journal.save(row)
                        return output(row)
                    reason = "service_not_ready"
                else:
                    reason = "previous_version"
        except (RuntimeError, ValueError, OSError) as exc:
            reason = reason_of(exc)
            if reason not in ("unreachable", "timeout"):
                break
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            break
        time.sleep(min(2.0, remaining))
    if cfg.get("backup_id"):
        try:
            with connection(cfg, backup=True) as direct:
                rescue(direct, cfg)
                if confirmed(direct, row):
                    installed = True
                    row["installed_version"] = row["version"]
                    if owner_disabled(direct):
                        row.update(status="INSTALLED_DISABLED", reason="disabled")
                        journal.save(row)
                        return output(row)
        except (RuntimeError, ValueError, OSError) as exc:
            row["backup_error"] = reason_of(exc)
    if installed:
        row["status"] = "INSTALLED_NOT_REACHABLE"
    elif row["status"] not in ("CREATED", "PREPARING", "STAGED", "NEEDS_USER_ACTION"):
        row["status"] = "UNKNOWN"
    if row["status"] != "NEEDS_USER_ACTION":
        row["reason"] = reason
    row["elapsed_ms"] = round(1000 * (time.monotonic()-started))
    journal.save(row)
    return output(row)


def execute(cfg, journal):
    with journal.lock():
        previous = journal.load()
        action = cfg["action"]
        if action == "status":
            return output(previous) if previous else dict(status="BLOCKED", reason="no_operation")
        if action == "resume":
            require(previous and previous["operation"] == cfg["approve"], "operation_mismatch")
            if previous["status"] not in PENDING:
                return output(previous)
            return finish(journal, cfg, previous)
        if previous.get("status") in PENDING:
            return dict(output(previous), reason="resume_required")
        cfg = pinned(cfg)
        pin = identity_pin(cfg)
        with contextlib.ExitStack() as stack:
            independent = None
            backup = "none"
            if cfg.get("backup_id"):
                independent = stack.enter_context(connection(cfg, backup=True))
                backup = rescue(independent, cfg)
            if cfg.get("via_backup"):
                require(independent, "missing_rescue")
                link = independent
            else:
                link = stack.enter_context(connection(cfg))
                require(link.transport == "ssh", "ssh_required")
                if independent:
                    require(link.target != independent.target, "same_transport")
            original, mode, release = check_ready(link, cfg)
            require(pin == identity_pin(cfg), "profile_changed")
            capability = device_profile(link, cfg, release, original, mode) if not release["current"] else None
            op = fingerprint(pin, capability, original["sha256"], release["sha256"], mode, backup,
                             cfg.get("via_backup", False), release["flavor"], previous.get("operation"))
            row = dict(release, operation=op, pin=pin, mode=mode, backup=backup, uid=original["uid"],
                       previous_sha256=original["sha256"], ssh_verified=False)
            if release["current"]:
                return output(dict(row, status="ALREADY_CURRENT", installed_version=original["version"]))
            row["profile"] = capability
            # Do not assume an OEM allows unattended foreground-service restarts.
            proved = (previous.get("status") == "VERIFIED" and previous.get("ssh_verified") is True
                      and previous.get("profile") == capability and previous.get("pin") == pin
                      and previous.get("sha256") == original["sha256"])
            if not proved and not independent:
                return output(dict(row, status="BLOCKED", reason="unproven_recovery"))
            if action == "check":
                return output(dict(row, status="READY", reason="preflight_passed"))
            require(action == "apply" and cfg.get("approve") == op, "approval_mismatch")
            row.update(status="PREPARING", reason="approved")
            journal.save(row)

            def stage(name, session_id):
                if name == "INSTALLING":
                    require(pin == identity_pin(cfg), "profile_changed")
                    require(package_state(link) == original and source_mode(link) == mode, "source_changed")
                    require(device_profile(link, cfg, release, original, mode) == capability, "profile_changed")
                    if independent:
                        require(rescue(independent, cfg) == backup, "rescue_lost")
                row.update(status=name, session_id=session_id, reason="install_session")
                journal.save(row)

            result = install(cfg["adb"], link.target, Path(cfg["apk"]), release["sha256"],
                             release["bytes"], cfg["serial"], cfg["model"], 0, stage)
            row.update(result)
            journal.save(row)
        if row["status"] != "RECONNECTING":
            return output(row)
        return finish(journal, cfg, row)


def parser():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("action", choices=["check", "apply", "status", "resume"])
    p.add_argument("--serial", required=True)
    p.add_argument("--model")
    p.add_argument("--host")
    p.add_argument("--ssh-port", type=int, default=19191)
    p.add_argument("--key", type=Path)
    p.add_argument("--known-hosts", type=Path)
    p.add_argument("--host-key-alias")
    p.add_argument("--state-dir", type=Path, default=Path.home() / ".adbssh-updates")
    p.add_argument("--apk", type=Path)
    p.add_argument("--manifest", type=Path)
    p.add_argument("--flavor", choices=["full", "rustore", "huawei"])
    p.add_argument("--backup-id", type=int, default=0, help="independent authorized platform transport ID")
    p.add_argument("--via-backup", action="store_true", help="use that system path if application SSH is down")
    p.add_argument("--approve", metavar="OPERATION", help="exact operation ID returned by check")
    p.add_argument("--wait", type=int, default=30)
    p.add_argument("--timeout", type=int, default=8)
    for tool in ("adb", "ssh", "aapt", "apksigner"):
        p.add_argument("--"+tool, default=shutil.which(tool))
    return p


def main(argv=None):
    cfg = vars(parser().parse_args(argv))
    try:
        require(re.fullmatch(r"[a-zA-Z0-9_.-]{1,128}", cfg["serial"]), "serial")
        if cfg["action"] != "status":
            require(all(cfg[k] for k in ("model", "host", "key", "known_hosts", "adb", "ssh")),
                    "missing_profile")
            require(1 <= cfg["wait"] <= 120 and 1 <= cfg["timeout"] <= 30, "timeout_limit")
            require(0 < cfg["ssh_port"] <= 65535 and cfg["backup_id"] >= 0, "invalid_profile")
            for k in ("key", "known_hosts"):
                cfg[k] = str(cfg[k].resolve(strict=True))
            if cfg["action"] != "resume":
                require(all(cfg[k] for k in ("apk", "manifest", "flavor", "aapt", "apksigner")),
                        "missing_release")
        result = execute(cfg, Journal(cfg["state_dir"], cfg["serial"]))
    except (ValueError, RuntimeError, OSError, KeyError, IndexError, TypeError) as exc:
        result = {"status":"BLOCKED", "reason":reason_of(exc)}
    print(json.dumps(result,sort_keys=True))
    return 0 if result["status"] in TERMINAL | {"READY"} else 2


if __name__ == "__main__":
    sys.exit(main())

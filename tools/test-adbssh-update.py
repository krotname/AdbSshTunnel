import contextlib
import hashlib
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import adbssh_update as updater


class Phone:
    choice = "unknown"

    def __init__(self):
        self.code = 55
        self.version = "4.0.2"
        self.mode = "root"
        self.target = "@51"
        self.transport = "ssh"
        self.uid = 10012
        self.up = True
        self.calls = 0
        self.digest = "a" * 64

    def check(self):
        if not self.up:
            raise RuntimeError("unreachable")

    def shell(self, cmd):
        self.check()
        if cmd.startswith("pm path"): return "package:/data/app/~~A_b-c==/tunnel==/base.apk\n"
        if cmd.startswith("dumpsys package"):
            return f"  appId={self.uid}\n    versionCode={self.code} targetSdk=36\n  versionName={self.version}\n"
        if cmd.startswith("sha256sum "): return self.digest + "  " + cmd.split()[1]
        if cmd.startswith("dumpsys activity service"):
            return "ssh_enabled=true root_mode=" + ("true" if self.mode == "root" else "false")
        if cmd.startswith("content call "): return self.choice
        if cmd == "id -u": return "2000"
        if cmd == "getprop ro.build.fingerprint": return "same-system"
        raise AssertionError(cmd)


class ProtocolTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.pin = self.root / "pin"
        self.pin.write_text("pinned", encoding="utf8")
        self.cfg = dict(action="check", serial="dummy", model="example", adb="adb", key="reference",
                        host="device.example", known_hosts=self.pin, flavor="full", apk="update.apk",
                        backup_id=9, wait=0)
        self.store = updater.Journal(self.root, "dummy")
        self.phone = Phone()
        self.sessions = []
        self.ssh_count = 0
        self.release = dict(before_version="4.0.2", before_code=55, version="4.1.0", code=56,
                            sha256="b" * 64, bytes=1024, certificate_sha256="c" * 64, flavor="full", current=False)
        self.client = "original"
        self.mock("client_fingerprint", lambda cfg: self.client)
        self.mock("connection", self.connection)
        self.real_rescue = updater.rescue
        self.mock("rescue", lambda *args: "usb")
        self.mock("check_ready", self.ready)
        self.mock("install", self.install)

    def mock(self, key, replacement):
        ctx = patch.object(updater, key, replacement)
        ctx.start()
        self.addCleanup(ctx.stop)

    @contextlib.contextmanager
    def connection(self, cfg, backup=False):
        if backup:
            other = Phone()
            other.transport, other.target = "direct", "@9"
            other.digest, other.code, other.version = self.phone.digest, self.phone.code, self.phone.version
            yield other
        else:
            self.phone.check()
            self.ssh_count += 1
            yield self.phone

    def ready(self, link, cfg):
        return updater.package_state(link), link.mode, self.release

    def install(self, adb, target, apk, sha, size, serial, model, user, callback):
        self.sessions.append(target)
        for stage in ("CREATED", "STAGED", "INSTALLING"):
            callback(stage, 133)
            self.assertEqual(self.store.load()["status"], stage)
        self.phone.code, self.phone.version, self.phone.digest = 56, "4.1.0", sha
        return dict(status="RECONNECTING", reason="commit_unknown", session_id=133)

    def go(self, action="check", **fields):
        return updater.execute(dict(self.cfg, action=action, **fields), self.store)

    def test_check_has_no_phone_write_and_requires_independent_first_hop(self):
        self.assertEqual(self.go(backup_id=0)["status"], "BLOCKED")
        op = self.go()["operation"]
        self.assertFalse(self.store.path.exists())
        with self.assertRaisesRegex(ValueError, "approval_mismatch"):
            self.go("apply", approve=op + "0")
        self.assertFalse(self.sessions)

    def test_absent_service_requires_explicit_enabled_and_mode(self):
        self.phone.transport = "direct"
        for enabled, mode, expected in [("true", "true", "wireless"), ("true", "false", "root"),
                                        ("false", "true", "unknown"), ("true", "?", "unknown")]:
            replies = ["", "Result: Bundle[{enabled=" + enabled + "}]",
                       "Result: Bundle[{wireless=" + mode + "}]"]
            with patch.object(self.phone, "shell", side_effect=replies):
                self.assertEqual(updater.source_mode(self.phone), expected)

    def test_backup_command_error_is_normalized(self):
        import subprocess
        for error in (subprocess.TimeoutExpired("adb", 8), subprocess.CalledProcessError(1, "adb")):
            with patch("subprocess.run", side_effect=error):
                with self.assertRaisesRegex(RuntimeError, "invalid_rescue"):
                    self.real_rescue(self.phone, self.cfg)


    def test_huawei_diagnostic(self):
        for value, mode in [("true adb_mode=wireless", "wireless"), ("false adb_mode=wireless", "disabled"),
                            ("true adb_mode=other", "unknown"), ("true root_mode=truex", "unknown")]:
            with patch.object(self.phone, "shell", return_value="  ssh_enabled=" + value + "\n"):
                self.assertEqual(updater.service_state(self.phone), mode)

    def test_recovery_before_commit_requires_fresh_approval(self):
        for boundary in ("PREPARING", "CREATED", "STAGED"):
            def crash(*args):
                if boundary != "PREPARING":
                    args[-1](boundary, 91)
                raise RuntimeError("crash")
            self.mock("install", crash)
            op = self.go()["operation"]
            with self.assertRaisesRegex(RuntimeError, "crash"):
                self.go("apply", approve=op)
            self.assertEqual(self.go("resume", approve=op)["status"], "FAILED")
            self.assertNotEqual(self.go()["operation"], op)
            with self.assertRaisesRegex(ValueError, "approval_mismatch"):
                self.go("apply", approve=op)
        self.mock("install", self.install)
        self.assertEqual(self.go("apply", approve=self.go()["operation"])["status"], "VERIFIED")

    def test_rejected_session_requires_new_operation(self):
        self.mock("install", lambda *args: dict(status="FAILED", reason="commit_rejected", session_id=44))
        op = self.go()["operation"]
        self.assertEqual(self.go("apply", approve=op)["status"], "FAILED")
        self.assertNotEqual(self.go()["operation"], op)

    def test_rotated_key_invalidates_approval(self):
        op = self.go()["operation"]
        self.client = "other"
        with self.assertRaisesRegex(ValueError, "approval_mismatch"):
            self.go("apply", approve=op)
        self.assertEqual(self.sessions, [])

    def test_disabled_proven_only_by_direct_explicit_result(self):
        def offline(*args):
            result = self.install(*args)
            self.phone.up = False
            return result
        self.mock("install", offline)
        op = self.go()["operation"]
        self.assertEqual(self.go("apply", approve=op)["status"], "INSTALLED_NOT_REACHABLE")
        with patch.object(Phone, "choice", "Result: Bundle[{enabled=false}]"):
            self.assertEqual(self.go("resume", approve=op)["status"], "INSTALLED_DISABLED")
        self.assertEqual(len(self.sessions), 1)

    def test_current_version_never_installs(self):
        self.release["current"] = True
        self.assertEqual(self.go("apply")["status"], "ALREADY_CURRENT")
        self.assertFalse(self.sessions)

    def test_lost_reply_checked_once_and_next_update_can_be_cable_free(self):
        op = self.go()["operation"]
        self.assertEqual(self.go("apply", approve=op)["status"], "VERIFIED")
        self.assertEqual(self.ssh_count, 3)
        self.assertEqual(self.go("resume", approve=op)["status"], "VERIFIED")
        self.assertEqual(self.sessions, ["@51"])
        self.release.update(code=57, version="4.1.1", sha256="d"*64)
        self.assertEqual(self.go(backup_id=0)["status"], "READY")
        self.phone.mode = "wireless"
        self.assertEqual(self.go(backup_id=0)["status"], "BLOCKED")

    def test_lost_new_ssh_never_reports_installed_as_accessible(self):
        original = self.install
        def offline(*args):
            value = original(*args)
            self.phone.up = False
            return value
        self.mock("install", offline)
        op = self.go()["operation"]
        result = self.go("apply", approve=op)
        self.assertEqual(result["status"], "INSTALLED_NOT_REACHABLE")
        self.assertFalse(result["ssh_verified"])
        for _ in range(20):
            self.assertEqual(self.go("apply", approve=op)["reason"], "resume_required")
        self.phone.up = True
        self.assertEqual(self.go("resume", approve=op)["status"], "VERIFIED")
        self.assertEqual(len(self.sessions), 1)

    def test_never_replay_uncertain_install(self):
        token = self.go()["operation"]
        def interrupted(*args):
            args[-1]("INSTALLING", 88)
            raise RuntimeError("lost")
        self.mock("install", interrupted)
        with self.assertRaisesRegex(RuntimeError, "lost"): self.go("apply", approve=token)
        self.assertEqual(self.go("status")["status"], "INSTALLING")
        self.assertEqual(self.go("apply", approve=token)["reason"], "resume_required")
        self.assertEqual(self.go("resume", approve=token)["status"], "UNKNOWN")
        self.pin.write_text("changed", encoding="utf8")
        with self.assertRaisesRegex(ValueError, "profile_changed"): self.go("resume", approve=token)

    def test_device_lock_and_uid_change(self):
        with self.store.lock():
            with self.assertRaisesRegex(ValueError, "update_busy"): self.go()
        def changed(*args):
            result = self.install(*args)
            self.phone.uid += 1
            return result
        self.mock("install", changed)
        op = self.go()["operation"]
        self.assertNotEqual(self.go("apply", approve=op)["status"], "VERIFIED")

    def test_stop_before_commit_aborts(self):
        def stopped(*args):
            self.phone.mode = "wireless"
            args[-1]("INSTALLING", 888)
        self.mock("install", stopped)
        with self.assertRaisesRegex(ValueError, "source_changed"): self.go("apply", approve=self.go()["operation"])

    def test_pending_confirmation_is_not_failure_or_success(self):
        self.mock("install", lambda *args: dict(status="NEEDS_USER_ACTION",reason="confirm_on_device",session_id=3))
        token = self.go()["operation"]
        self.assertEqual(self.go("apply", approve=token)["status"], "NEEDS_USER_ACTION")
        self.assertEqual(self.go("resume", approve=token)["status"], "NEEDS_USER_ACTION")
        self.assertNotIn("device.example",self.store.path.read_text(encoding="utf8"))


if __name__ == "__main__":
    unittest.main()

"""Offline transcript tests: no adb executable or Android device needed."""
import base64
import hashlib
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from update_session import install


class SessionTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.apk = Path(directory.name) / "test.apk"
        self.data = bytes(range(256)) * 4096
        self.apk.write_bytes(self.data)
        self.args = dict(adb="fake-adb", target="@73", apk=self.apk,
                         sha256=hashlib.sha256(self.data).hexdigest(), size=len(self.data),
                         serial="TEST", model="Test Phone", user=0, on_event=self.event)
        self.calls = []
        self.inputs = []
        self.replies = {
            "devices -l": b"endpoint device transport_id:73\nother device transport_id:74",
            "id -u": b"2000", "getprop ro.serialno": b"TEST",
            "getprop ro.product.model": b"Test Phone", "am get-current-user": b"0",
            "cmd package path android": b"package:/system/framework/framework-res.apk",
            "pm install-create -r --user 0 -S 1048576": b"Success: created install session [42]",
            "pm install-write -S 1048576 42 base.apk -": b"Success: streamed 1048576 bytes",
            "pm install-commit 42": b"Success", "pm install-abandon 42": b"Success",
        }

    def event(self, stage, session):
        self.calls.append(f"{stage} {session}")

    def fake(self, argv, *, input=None, capture_output, timeout):
        self.calls.append(" ".join(argv))
        if argv == ["fake-adb", "devices", "-l"]:
            command = "devices -l"
        else:
            prefix = ["fake-adb", "-t", "73", "shell", "-T"]
            if input is None:
                prefix.append("-n")
            else:
                self.inputs.append(input)
            if argv[:len(prefix)] != prefix:
                raise ValueError("unexpected transport")
            command = " ".join(argv[len(prefix):])
            if input is not None:
                self.assertIn("base64 -d", command)
                self.assertIn("sha256sum", command)
                self.assertIn(self.args["sha256"], command)
                command = "pm " + command.split("pm ")[1].removesuffix(" <&5")
        response = self.replies[command]
        if isinstance(response, BaseException):
            raise response
        if isinstance(response, tuple):
            return subprocess.CompletedProcess(argv, *response)
        return subprocess.CompletedProcess(argv, 0, response + b"\n", b"")

    def invoke(self, **kwargs):
        self.calls.clear()
        self.inputs.clear()
        with patch("update_session.subprocess.run", self.fake):
            return install(**(self.args | kwargs))

    def pm(self):
        return [line.split("pm ")[-1].removesuffix(" <&5") for line in self.calls
                if "pm " in line or line.endswith(" 42") and not line.startswith("fake-adb")]

    def test_binary_snapshot_and_order(self):
        def replace(stage, session):
            self.event(stage, session)
            if stage == "CREATED":
                self.apk.write_bytes(b"x" * len(self.data))

        result = self.invoke(target="endpoint", on_event=replace)
        self.assertEqual(result, dict(status="RECONNECTING", reason="commit_accepted", session_id=42))
        self.assertEqual(len(self.inputs), 1)
        self.assertNotIn(b"\x1a", self.inputs[0])
        self.assertEqual(base64.b64decode(self.inputs[0], validate=True), self.data)
        self.assertEqual(self.calls.count("fake-adb devices -l"), 1)
        self.assertEqual(self.pm(), ["install-create -r --user 0 -S 1048576", "CREATED 42",
                                     "install-write -S 1048576 42 base.apk -", "STAGED 42",
                                     "INSTALLING 42", "install-commit 42"])

    def test_local_refusal(self):
        for args in ({"user": 10}, {"user": False}, {"sha256": "0" * 64}, {"size": 2},
                     {"size": 2**30}, {"target": "@73;id"}, {"serial": ""}):
            with self.subTest(args=args):
                self.assertEqual(self.invoke(**args)["status"], "FAILED")
                self.assertEqual(self.calls, [])

    def test_no_transport_fallback(self):
        for row in (b"other device transport_id:73", b"endpoint offline transport_id:73",
                    b"endpoint device", b"endpoint device transport_id:73\nendpoint device transport_id:74"):
            self.replies["devices -l"] = row
            self.assertEqual(self.invoke(target="endpoint")["status"], "FAILED")
            self.assertEqual(self.calls, ["fake-adb devices -l"])

    def test_identity_and_system_service(self):
        for key in ("id -u", "getprop ro.serialno", "getprop ro.product.model",
                    "am get-current-user", "cmd package path android"):
            with patch.dict(self.replies, {key: b"wrong"}):
                self.assertEqual(self.invoke()["status"], "FAILED")
                self.assertEqual(self.pm(), [])

    def test_lost_identity_even_during_cleanup(self):
        def switch(stage, session):
            if stage == "STAGED":
                self.replies["getprop ro.serialno"] = b"OTHER"

        self.assertEqual(self.invoke(on_event=switch)["reason"], "serial_mismatch")
        self.assertEqual(len(self.pm()), 2)

    def test_unknown_session_is_not_ours(self):
        self.replies["pm install-create -r --user 0 -S 1048576"] = b"Error [999]"
        self.assertEqual(self.invoke()["session_id"], 0)
        self.assertEqual(len(self.pm()), 1)

    def test_failed_write(self):
        for error in (b"Success", b"Success: streamed 4 bytes", BrokenPipeError(),
                      (1, b"", b"Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]")):
            self.replies["pm install-write -S 1048576 42 base.apk -"] = error
            self.assertEqual(self.invoke()["status"], "FAILED")
            self.assertEqual(self.pm()[3:], ["install-abandon 42"])

    def test_journal_barriers(self):
        for barrier in ("CREATED", "STAGED", "INSTALLING"):
            def interrupt(stage, session):
                if stage == barrier:
                    raise KeyboardInterrupt()

            self.assertEqual(self.invoke(on_event=interrupt)["status"], "FAILED")
            self.assertNotIn("install-commit 42", self.pm())
            self.assertEqual(self.pm()[-1], "install-abandon 42")

    def test_commit_outcomes(self):
        for response, status in ((b"Success", "RECONNECTING"), (b"", "RECONNECTING"),
                                 (subprocess.TimeoutExpired("adb", 1), "RECONNECTING"),
                                 (KeyboardInterrupt(), "RECONNECTING"),
                                 ((1, b"", b"transport lost"), "RECONNECTING"),
                                 (b"Failure [INSTALL_FAILED_ABORTED]", "FAILED"),
                                 (b"STATUS_PENDING_USER_ACTION", "NEEDS_USER_ACTION")):
            self.replies["pm install-commit 42"] = response
            self.assertEqual(self.invoke()["status"], status)
            self.assertEqual(self.pm().count("install-commit 42"), 1)
            self.assertNotIn("install-abandon 42", self.pm())
            self.assertNotIn("fake-adb devices -l", self.calls)


if __name__ == "__main__":
    unittest.main()

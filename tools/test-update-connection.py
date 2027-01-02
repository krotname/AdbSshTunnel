"""Offline tests. No real ssh, adb, device, or network."""

import io
from pathlib import Path
import subprocess
import unittest
from unittest.mock import patch

import update_connection as update


ENDPOINT = "127.0.0.1:45678"
PROFILE = dict(adb="fake-adb", ssh="fake-ssh", host="phone.example", serial="SERIAL",
               model="Phone Model", host_key_alias="pinned", backup_id=12, timeout=1,
               key=__file__, known_hosts=__file__)


FINGERPRINT = "SHA256:gnDfULwoGkHCZ0cpikt5ZjeLoa9Yyo7dmFepI3UZQWc"


class Process:
    def __init__(self, logs):
        self.stderr = io.BytesIO(logs)
        self.done = False
        self.waited = False

    def poll(self):
        return 0 if self.done else None

    def terminate(self):
        self.done = True

    def wait(self, timeout=None):
        assert self.done
        self.waited = True


class ConnectionTest(unittest.TestCase):
    def setUp(self):
        self.rows = {"SERIAL": ("device", 12), "127.0.0.1:9999": ("device", 9)}
        self.log = b"debug1: Entering interactive session.\n"
        self.identity = "SERIAL\nPhone Model\n0\n"
        self.processes = []
        self.commands = []
        self.reply = "connected to " + ENDPOINT
        self.ssh = self.enterContext(patch.object(subprocess, "Popen", side_effect=self.start))
        self.enterContext(patch.object(subprocess, "run", side_effect=self.adb))
        self.enterContext(patch.object(update, "_port", return_value=45678))

    def start(self, args, **kwargs):
        self.processes.append(Process(self.log))
        return self.processes[-1]

    def adb(self, args, **kwargs):
        self.assertEqual(args[0], "fake-adb")
        self.assertEqual(kwargs["timeout"], 1)
        cmd = args[1:]
        self.commands.append(cmd)
        out = ""
        if cmd == ["devices", "-l"]:
            out = "List of devices attached\n" + "".join(
                f"{name}   {state} model:Phone_Model transport_id:{tid}\n"
                for name, (state, tid) in self.rows.items())
        elif cmd == ["connect", ENDPOINT]:
            self.rows[ENDPOINT] = ("device", 54)
            out = self.reply
        elif cmd == ["disconnect", ENDPOINT]:
            self.assertEqual(self.rows.pop(ENDPOINT)[1], 54)
        else:
            self.assertEqual(cmd[0], "-t")
            self.assertEqual(cmd[1], "54" if ENDPOINT in self.rows else "12")
            if cmd[2] == "shell":
                self.assertEqual(cmd[3:5], ["-T", "-n"])
                if cmd[5] == "timeout":
                    raise subprocess.TimeoutExpired(args, 1)
                if cmd[5] == "probe":
                    out = "ok\n"
                else:
                    self.assertEqual(cmd[5], "getprop ro.serialno && getprop ro.product.model && am get-current-user")
                    out = self.identity
            else:
                self.assertEqual(cmd[2:], ["pull", "/device/base.apk", str(Path("base.apk").absolute())])
        return subprocess.CompletedProcess(args, 0, out, "")

    def tearDown(self):
        for proc in self.processes:
            self.assertTrue(proc.waited and proc.stderr.closed)
        self.assertEqual(self.rows.get("127.0.0.1:9999"), ("device", 9))

    def test_fresh_process_and_cleanup_after_timeouts(self):
        for _ in range(20):
            with self.assertRaisesRegex(RuntimeError, "^timeout$"), update.connection(PROFILE) as c:
                self.assertEqual((c.transport, c.target), ("ssh", "@54"))
                self.assertEqual(c.shell("probe"), "ok\n")
                c.pull("/device/base.apk", Path("base.apk"))
                c.shell("timeout")
            self.assertNotIn(ENDPOINT, self.rows)
        self.assertEqual(len(self.processes), 20)
        args = self.ssh.call_args.args[0]
        self.assertEqual(args[-5:], ["-p", "19191", "-L", ENDPOINT + ":127.0.0.1:5555", "adb@phone.example"])
        for opt in ("-N", "-F", "StrictHostKeyChecking=yes", "BatchMode=yes", "IdentitiesOnly=yes",
                    "IdentityAgent=none", "HostKeyAlias=pinned", "GlobalKnownHostsFile=none"):
            self.assertIn(opt, args)

    def test_direct(self):
        with update.connection(PROFILE, backup=True) as c:
            self.assertEqual((c.transport, c.target), ("direct", "@12"))
            c.check()
        with self.assertRaisesRegex(RuntimeError, "^unreachable$"):
            c.shell("probe")
        for tid in (None, 0, -1, True, 9, 999):
            with self.assertRaises(RuntimeError), update.connection(dict(PROFILE, backup_id=tid), True):
                self.fail()
        self.ssh.assert_not_called()
        self.assertTrue(all(cmd[0] in ("devices", "-t") for cmd in self.commands))

    def test_backup_requires_usb_or_authorized_mdns(self):
        del self.rows["SERIAL"]
        for name in ("OTHER", "192.0.2.1:5555", "adb-OTHER-abc._adb-tls-connect._tcp"):
            self.rows[name] = ("device", 12)
            with self.assertRaises(RuntimeError), update.connection(PROFILE, True):
                self.fail()
            del self.rows[name]
        self.rows["adb-SERIAL-abc._adb-tls-connect._tcp"] = ("device", 12)
        with update.connection(PROFILE, True) as c:
            self.assertEqual(c.target, "@12")

    def test_wrong_identity(self):
        for field in ("SERIAL", "Phone Model", "0"):
            self.identity = "SERIAL\nPhone Model\n0\n".replace(field, "other")
            with self.assertRaisesRegex(RuntimeError, "^identity$"), update.connection(PROFILE):
                self.fail()
            self.assertNotIn(ENDPOINT, self.rows)

    def test_profile(self):
        for field, value in (("host", "-oBad"), ("host", "x@y"), ("host_key_alias", "x y"),
                             ("host_key_alias", "x\n"), ("key", ""), ("known_hosts", " "),
                             ("serial", ""), ("model", ""), ("timeout", 0), ("ssh_port", 65536)):
            with self.assertRaisesRegex(RuntimeError, "^configuration$"), update.connection(dict(PROFILE, **{field: value})):
                self.fail()
        self.ssh.assert_not_called()
        self.assertFalse(self.commands)

    def test_client_fingerprint(self):
        profile = dict(PROFILE, ssh=str(Path(__file__).with_name("ssh.exe").absolute()))
        line = b"ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIAMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMD comment\n"
        with patch.object(subprocess, "run") as run:
            run.return_value = subprocess.CompletedProcess([], 0, line)
            self.assertEqual(update.client_fingerprint(profile), FINGERPRINT)
            args = run.call_args.args[0]
            self.assertEqual(args, [str(Path(profile["ssh"]).with_name("ssh-keygen.exe")),
                                    "-y", "-P", "", "-f", Path(__file__).resolve().as_posix()])
            for stream in ("stdin", "stderr"):
                self.assertEqual(run.call_args.kwargs[stream], subprocess.DEVNULL)
            for code, output in ((1, line), (0, b"bad"), (0, b"key !!!"), (0, b"key YWJj")):
                run.return_value = subprocess.CompletedProcess([], code, output)
                with self.assertRaisesRegex(RuntimeError, "^auth$"):
                    update.client_fingerprint(profile)
        with self.assertRaisesRegex(RuntimeError, "^configuration$"):
            update.client_fingerprint(PROFILE)

    def test_server_accepts_exact_key_before_ready(self):
        profile = dict(PROFILE, expected_client=FINGERPRINT)
        ready = self.log
        accepted = f"debug1: Server accepts key: path name ED25519 {FINGERPRINT} explicit\n".encode()
        for log in (ready, ready + accepted, accepted.replace(b"accepts", b"offers") + ready,
                    accepted.replace(b"SHA256:", b"SHA256:X") + ready,
                    accepted.replace(FINGERPRINT.encode(), b"SHA256:" + b"A" * 43) + ready):
            self.log = log
            with self.assertRaisesRegex(RuntimeError, "^auth$"), update.connection(profile):
                self.fail()
        self.assertFalse(self.commands)
        self.log = accepted + ready
        with update.connection(profile) as client:
            self.assertEqual(client.transport, "ssh")

    def test_ssh_errors_are_redacted(self):
        for log, category in ((b"Host key verification failed", "host_key"), (b"Permission denied", "auth"),
                              (b"Connection refused", "unreachable"), (b"bad option", "configuration")):
            self.log = log + b" private info\n"
            with self.assertRaisesRegex(RuntimeError, f"^{category}$"), update.connection(PROFILE):
                self.fail()
        self.assertFalse(self.commands)

    def test_stale_port(self):
        self.rows[ENDPOINT] = ("offline", 15)
        with self.assertRaisesRegex(RuntimeError, "^port_conflict$"), update.connection(PROFILE):
            self.fail()
        self.assertEqual(self.commands, [["devices", "-l"]])

    def test_replaced_transport(self):
        with update.connection(PROFILE):
            self.rows[ENDPOINT] = ("device", 99)
        self.assertEqual(self.rows[ENDPOINT][1], 99)

    def test_cleanup_cannot_hide_identity_failure(self):
        self.identity = "other"
        def fail_cleanup(args, **kwargs):
            if args[1] == "disconnect":
                raise subprocess.TimeoutExpired(args, 1)
            return self.adb(args, **kwargs)

        with patch.object(subprocess, "run", side_effect=fail_cleanup):
            with self.assertRaisesRegex(RuntimeError, "^identity$"), update.connection(PROFILE):
                self.fail()

    def test_racing_connect(self):
        self.reply = "already connected to " + ENDPOINT
        with self.assertRaises(RuntimeError), update.connection(PROFILE):
            self.fail()
        self.assertIn(ENDPOINT, self.rows)


if __name__ == "__main__":
    unittest.main()

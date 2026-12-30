"""Only fake CLI processes and local loopback sockets, including integration tests."""

import base64
import hashlib
import json
import socket
import socketserver
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from unittest import mock

import diagnose as d


FIXTURE = [sys.executable, "-I", "-S", "-B", str(Path(__file__).with_name("fixture_tool.py").resolve())]
SERVICE = "adb-sample-1"
MDNS = f"{SERVICE} {d.TLS}. 192.0.2.8:4343"
IDENTITY = "sample-1\nTest device"


class Commands(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)
        self.pin = self.folder / "pin file"
        self.pin.write_text("fixture ssh-ed25519 Zml4dHVyZQ==\n", encoding="ascii")
        self.identity = self.folder / "mock identity"
        self.identity.touch()
        digest = base64.b64encode(hashlib.sha256(b"fixture").digest()).decode().rstrip("=")
        self.argv = ["--host", "192.0.2.7", "--ssh-port", "2222", "--user", "tester",
                     "--known-hosts", str(self.pin), "--fingerprint", "SHA256:" + digest,
                     "--identity", str(self.identity), "--remote-port", "3333",
                     "--serial", "sample-1", "--model", "Test device"]
        self.opts = d.parse(self.argv)


class Rules(Commands):
    def test_single_attempt_and_explicit_pin(self):
        self.assertEqual(self.opts.attempts, 1)
        self.assertIsNone(self.opts.service)
        alias, _ = d.pin(self.opts)
        args = d.ssh_args(self.opts, alias, self.opts.host)
        self.assertEqual(args[:2], ["-F", "none"])
        self.assertEqual(args[-3:], ["-W", "127.0.0.1:3333", self.opts.host])
        for opt in ("StrictHostKeyChecking=yes", "GlobalKnownHostsFile=none",
                    "HostKeyAlias=fixture", "IdentityAgent=none", "ControlPath=none",
                    "ProxyCommand=none", "PermitLocalCommand=no", "UpdateHostKeys=no"):
            self.assertIn("-o" + opt, args)
        self.opts.fingerprint = "SHA256:wrong"
        with self.assertRaisesRegex(d.Failure, "pin-mismatch"):
            d.pin(self.opts)

    def test_reject_wildcards_and_additional_trusted_keys(self):
        for line in ("* ssh-ed25519 Zml4dHVyZQ==", "a ssh-ed25519 Zml4dHVyZQ==\nsecond key"):
            self.pin.write_text(line)
            with self.assertRaises(d.Failure):
                d.pin(self.opts)

    def test_mdns_is_exact_and_unambiguous(self):
        noise = "other _adb-tls-connect._tcp 192.0.2.1:4\n" * 5000
        self.assertEqual(d.selected_service(noise + MDNS, SERVICE), ("192.0.2.8", "192.0.2.8:4343"))
        for rows in (MDNS + "\n" + MDNS, MDNS.replace("connect", "pairing"),
                     MDNS.replace(SERVICE, SERVICE + "-other"), MDNS + " extraneous",
                     MDNS.replace(":4343", ":65536"), MDNS.replace("192.0.2.8", "127.0.0.1")):
            with self.subTest(rows=rows), self.assertRaises(d.Failure):
                d.selected_service(rows, SERVICE)

    def test_reject_invalid_arguments(self):
        for args in (["--local-port", "1"], ["--seconds", "9999"], ["--user=-oProxyCommand=yes"],
                     ["--service", "wild*"], ["--remote-port", "65536"], ["--model", " "]):
            with self.assertRaises(d.Failure):
                d.parse(self.argv + args)
        with self.assertRaises(d.Failure):
            d.address("-oProxyCommand=something")

    def test_no_second_try_after_identity_or_authorization_failure(self):
        self.opts.attempts = 3
        self.opts.service = SERVICE
        for reason in ("Permission denied", "Host key verification failed", "unauthorized",
                       "HOST KEY HAS CHANGED: timeout", "unknown"):
            self.assertIs(type(d.transport_error(reason)), d.Failure)

    def test_finite_budget_and_no_service_on_reset(self):
        self.opts.attempts = 3
        self.opts.service = SERVICE
        diag = d.Diagnostic(self.opts, FIXTURE + ["adb"], [])
        diag.primary = mock.Mock(side_effect=d.Transient("lost"))
        diag.reserve = mock.Mock()
        with mock.patch.object(d.time, "sleep"), self.assertRaises(d.Transient):
            diag.run()
        self.assertEqual(diag.primary.call_count, 3)
        diag.reserve.assert_not_called()


class FakeServer(socketserver.StreamRequestHandler):
    def handle(self):
        op = self.rfile.read(4)
        if op == b"000c":
            assert self.rfile.read(12) == b"host:version"
            self.wfile.write(self.server.version)
        else:
            assert op == b"TEST"
            args = json.loads(self.rfile.readline())
            self.server.calls.append(args)
            self.wfile.write(self.server.reply(args).encode())


class Integration(Commands):
    def setUp(self):
        super().setUp()
        self.server = socketserver.TCPServer((d.LOOPBACK, 0), FakeServer)
        self.server.version = b"OKAY00040029"
        self.server.calls = []
        self.server.reply = self.reply
        self.opts.adb_server_port = self.server.server_address[1]
        self.opts.service = SERVICE
        self.endpoint = None
        self.properties = IDENTITY
        self.reserve = f"{SERVICE}.{d.TLS} device transport_id:9"
        self.current_id = 11
        self.ssh = None
        thread = threading.Thread(target=self.server.serve_forever, args=(0.03,))
        thread.start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(thread.join)
        self.addCleanup(self.server.shutdown)

    def reply(self, args):
        if args == ["devices", "-l"]:
            local = f"{self.endpoint} device transport_id:{self.current_id}" if self.endpoint else ""
            return f"List of devices attached\n{self.reserve}\n{local}\n"
        if args == ["mdns", "services"]:
            return MDNS
        if args[0] == "connect":
            host, port = args[1].split(":")
            assert host == d.LOOPBACK
            self.ssh = socket.create_connection((host, int(port)), timeout=1)
            try:
                self.ssh.sendall(b"hello")
                if self.ssh.recv(5) != b"hello":
                    raise OSError()
            except OSError:
                self.ssh.close()
                return "connection timed out"
            self.endpoint = args[1]
            return "connected to " + self.endpoint
        if args[:1] == ["-t"]:
            assert args[2:] == ["shell", "getprop ro.serialno; getprop ro.product.model"]
            if args[1] == "11":
                self.ssh.sendall(b"identity")
                assert self.ssh.recv(8) == b"identity"
            else:
                assert args[1] == "9"
            return self.properties
        if args == ["disconnect", self.endpoint]:
            self.ssh.close()
            self.endpoint = None
            return "disconnected"
        raise AssertionError(args)

    def execute(self, mode="ok"):
        before = set(threading.enumerate())
        diag = d.Diagnostic(self.opts, FIXTURE + ["adb"], FIXTURE + ["ssh", mode])
        try:
            return diag.run()
        finally:
            if self.ssh:
                self.ssh.close()
            self.assertEqual(set(threading.enumerate()), before)

    def test_owned_forward_and_cleanup(self):
        self.assertEqual(self.execute(), {"status": "ok", "attempts": 1})
        self.assertIsNone(self.endpoint)
        self.assertEqual(self.server.calls[-1][0], "disconnect")
        self.assertNotIn(["mdns", "services"], self.server.calls)

    def test_wrong_target_stops_and_cleans_own_transport(self):
        self.opts.attempts = 3
        self.properties = "sample-1\nUnexpected model"
        with self.assertRaisesRegex(d.Failure, "identity-mismatch"):
            self.execute()
        self.assertIsNone(self.endpoint)
        self.assertEqual(sum(a[0] == "connect" for a in self.server.calls), 1)
        self.assertNotIn(["mdns", "services"], self.server.calls)

    def test_refused_key_does_not_allow_fallback(self):
        self.opts.attempts = 2
        with self.assertRaisesRegex(d.Failure, "trust-or-access-refused"):
            self.execute("deny")
        self.assertNotIn(["mdns", "services"], self.server.calls)

    def test_foreign_port_never_receives_adb(self):
        with d.bound(0) as other:
            self.opts.local_port = other.getsockname()[1]
            with self.assertRaisesRegex(d.Failure, "local-port-unavailable"):
                self.execute()
            other.settimeout(0.05)
            with self.assertRaises(socket.timeout):
                other.accept()
        self.assertFalse(self.server.calls)

    def test_preexisting_transport_not_disconnected(self):
        with d.bound(0) as other:
            self.opts.local_port = other.getsockname()[1]
        self.endpoint = f"127.0.0.1:{self.opts.local_port}"
        with self.assertRaisesRegex(d.Failure, "existing-transport"):
            self.execute()
        self.assertEqual(self.server.calls, [["devices", "-l"]])

    def test_timeout_and_moved_address(self):
        self.opts.attempts = 2
        self.assertEqual(self.execute("moved"), {"status": "recovered", "attempts": 2})
        self.assertEqual([a[1] for a in self.server.calls if a[0] == "-t"], ["9", "11"])
        self.assertEqual(sum(a[0] == "disconnect" for a in self.server.calls), 1)

    def test_single_shot_does_not_overstate_reserve(self):
        self.assertEqual(self.execute("moved"), {"status": "reserve-only", "attempts": 1})
        self.assertFalse(any(a[0] == "disconnect" for a in self.server.calls))

    def test_reject_wrong_reserve_serial(self):
        self.opts.attempts = 2
        self.properties = "other-1\nTest device"
        with self.assertRaisesRegex(d.Failure, "identity-mismatch"):
            self.execute("moved")
        self.assertEqual(sum(a[0] == "connect" for a in self.server.calls), 1)

    def test_lost_adb_rebuilds_both_connections_without_mdns(self):
        self.opts.attempts = 2
        original = d.Diagnostic.verify
        attempts = []

        def verify(diag, record):
            attempts.append(record)
            if len(attempts) == 1:
                self.ssh.close()
                raise d.Transient("transport-lost")
            return original(diag, record)

        with mock.patch.object(d.Diagnostic, "verify", verify):
            self.assertEqual(self.execute(), {"status": "recovered", "attempts": 2})
        self.assertEqual(len(attempts), 2)
        self.assertEqual([a[0] for a in self.server.calls if a[0] in ("connect", "disconnect")],
                         ["connect", "disconnect", "connect", "disconnect"])
        self.assertNotIn(["mdns", "services"], self.server.calls)

    def test_changed_transport_not_disconnected(self):
        def replaced(args):
            result = self.reply(args)
            if args[0] == "-t":
                self.current_id = 12
            return result

        self.server.reply = replaced
        with self.assertRaisesRegex(d.Failure, "transport-changed"):
            self.execute()
        self.assertFalse(any(a[0] == "disconnect" for a in self.server.calls))

    def test_advertisement_alone_does_not_grant_access(self):
        self.opts.attempts = 2
        self.reserve = ""
        with self.assertRaisesRegex(d.Failure, "paired-transport-unavailable"):
            self.execute("moved")
        self.assertEqual(sum(a[0] == "connect" for a in self.server.calls), 1)
        self.assertFalse(any(a[0] == "disconnect" for a in self.server.calls))

    def test_interrupt_cleans_up_and_does_not_retry(self):
        self.opts.attempts = 3
        with mock.patch.object(d.Diagnostic, "verify", side_effect=KeyboardInterrupt), self.assertRaises(KeyboardInterrupt):
            self.execute()
        self.assertIsNone(self.endpoint)
        self.assertEqual(sum(a[0] == "connect" for a in self.server.calls), 1)

    def test_elapsed_budget_never_connects(self):
        diag = d.Diagnostic(self.opts, FIXTURE + ["adb"], FIXTURE + ["ssh", "ok"])
        diag.deadline = 0
        with self.assertRaisesRegex(d.Failure, "budget-exhausted"):
            diag.run()
        self.assertFalse(self.server.calls)

    def test_authentication_error_on_reserve_is_terminal(self):
        self.opts.attempts = 3
        self.reserve = f"{SERVICE}.{d.TLS} unauthorized transport_id:9"
        with self.assertRaisesRegex(d.Failure, "adb-not-authorized"):
            self.execute("moved")
        self.assertFalse(any(a[0] in ("disconnect", "-t") for a in self.server.calls))

    def test_incompatible_server_not_replaced(self):
        self.server.version = b"OKAY00040028"
        with self.assertRaisesRegex(d.Failure, "adb-server-version-mismatch"):
            self.execute()
        self.assertFalse(self.server.calls)
